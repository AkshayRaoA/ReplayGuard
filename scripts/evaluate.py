"""Measure independent controlled regressions and replay performance on a disposable Compose stack."""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import json
import math
import os
from pathlib import Path
import platform
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
import uuid

from evaluation_mutations import CASES, CONTROLS, inject
from run_regression import (ROOT, archive_revision, build, command, expect_json, jar_for,
                            read_json, request, validate_fixture, write_json)


@contextmanager
def stack(baseline_jar: Path, candidate_jar: Path, engine_jar: Path, revision: str):
    name = "rgeval" + uuid.uuid4().hex
    env = os.environ.copy()
    env.update({
        "SHOP_DB_PASSWORD": uuid.uuid4().hex, "RG_DB_PASSWORD": uuid.uuid4().hex,
        "RG_BASELINE_JAR": str(baseline_jar.resolve()), "RG_CANDIDATE_JAR": str(candidate_jar.resolve()),
        "RG_ENGINE_JAR": str(engine_jar.resolve()), "RG_BASELINE_ID": revision,
        "RG_CANDIDATE_ID": "evaluation-mutation-build", "RG_REPLAY_MAX_REQUESTS": "10000",
    })
    compose = ["docker", "compose", "-p", name, "-f", str(ROOT / "compose.yaml"),
               "-f", str(ROOT / "compose.evaluation.yaml")]
    try:
        command(compose + ["up", "-d", "--wait", "--wait-timeout", "240"], env=env)
        origins = {}
        for service in ("engine", "baseline", "candidate"):
            address = command(compose + ["port", service, "8080"], capture=True, env=env)
            if not re.fullmatch(r"127\.0\.0\.1:[0-9]+", address):
                raise RuntimeError("Evaluation service is not bound to loopback")
            origins[service] = "http://" + address
        yield origins, compose, env
    finally:
        result = subprocess.run(compose + ["down", "--volumes"], cwd=ROOT, env=env)
        if result.returncode:
            raise RuntimeError(f"Evaluation project {name} failed to clean up")


def select(origin: str, variant: str) -> None:
    status, _, _ = request(origin, "POST", "/__evaluation/mutations/" + variant)
    if status != 204:
        raise RuntimeError(f"Unable to select evaluation case {variant}: HTTP {status}")


def prepare_taxable_cart(origin: str) -> None:
    cart = expect_json(origin, "POST", "/carts", 201)["id"]
    if cart != 1000:
        raise RuntimeError("Fresh fixture cart did not receive deterministic ID 1000")
    for sku, quantity in (("LAMP", 2), ("PEN", 3)):
        expect_json(origin, "PUT", f"/carts/{cart}/items/{sku}", 200, {"quantity": quantity})


def fixture_with_taxable_cart() -> list:
    fixture = read_json(ROOT / "fixtures" / "traffic.json")
    fixture.extend([
        {"method": "GET", "path": "/carts/1000", "expectedStatus": 200},
        {"method": "POST", "path": "/cart/price", "body": {"cartId": 1000}, "expectedStatus": 200},
        {"method": "POST", "path": "/cart/price", "body": {"cartId": 1000, "coupon": "SAVE10"}, "expectedStatus": 200},
    ])
    validate_fixture(fixture)
    return fixture


def checked_request(origin: str, entry: dict, prefix: str = "", session: str | None = None) -> float:
    started = time.perf_counter()
    status, headers, _ = request(origin, entry["method"], prefix + entry["path"], entry.get("body"), session)
    elapsed = (time.perf_counter() - started) * 1000
    if status != entry["expectedStatus"]:
        raise RuntimeError(f"Fixture HTTP status mismatch for {entry['path']}: {status}")
    if session and not any(key.lower() == "x-recording-id" for key in headers):
        raise RuntimeError("Proxy capture ID missing")
    return elapsed


def warm(origins: dict, fixture: list, rounds: int = 3) -> None:
    # Exercise both applications directly before timing them.
    for _ in range(rounds):
        for entry in fixture:
            checked_request(origins["baseline"], entry)
            checked_request(origins["candidate"], entry)


def create_session(origin: str) -> str:
    return expect_json(origin, "POST", "/recordings/sessions", 201)["id"]


def seal(origin: str, session: str) -> None:
    status, _, _ = request(origin, "POST", f"/recordings/sessions/{session}/seal")
    if status != 204:
        raise RuntimeError(f"Could not seal evaluation session: HTTP {status}")


def capture(origin: str, fixture: list, workers: int) -> tuple[str, int]:
    session = create_session(origin)
    started = time.perf_counter()
    if workers == 1:
        for entry in fixture:
            checked_request(origin, entry, "/proxy", session)
    else:
        with ThreadPoolExecutor(max_workers=workers) as pool:
            list(pool.map(lambda entry: checked_request(origin, entry, "/proxy", session), fixture))
    duration = round((time.perf_counter() - started) * 1000)
    seal(origin, session)
    return session, duration


def replay(origin: str, session: str, count: int, workers: int, rules: dict) -> tuple[dict, dict]:
    run = expect_json(origin, "POST", "/replays", 201, {"sessionId": session, "parallelism": workers},
                      timeout=max(120, count * 12 / workers + 60))
    if (run["state"] != "COMPLETE" or run["total"] != count or run["successful"] != count
            or run["failed"] or run["skipped"]):
        raise RuntimeError(f"Replay {run['id']} incomplete: {run['successful']}/{count} valid pairs")
    report = expect_json(origin, "POST", f"/replays/{run['id']}/report", 200, rules, timeout=180)
    if report["comparisonFailures"]:
        raise RuntimeError(f"Unexpected comparison error in replay {run['id']}")
    return run, report


def pairs(origin: str, run_id: str, expected: int) -> list:
    after = 0
    rows = []
    while len(rows) < expected:
        page = expect_json(origin, "GET", f"/replays/{run_id}/results?after={after}&limit=100", 200)
        if not page:
            break
        rows.extend(page)
        after = page[-1]["sequence"]
    if len(rows) != expected:
        raise RuntimeError("Incomplete replay pair list")
    return rows


def find_expected(report: dict, target: tuple[str, str, str]) -> bool:
    endpoint, category, path = target
    return any(finding["path"] == endpoint and
               any(diff["category"] == category and diff["path"] == path
                   for diff in finding["assessment"]["differences"])
               for finding in report["findings"])


def evaluate_case(origins: dict, session: str, fixture: list, name: str, target: tuple | None,
                  rules: dict, destination: Path, timing: bool = False) -> dict:
    select(origins["candidate"], name)
    run, report = replay(origins["engine"], session, len(fixture), 4, rules)
    rows = pairs(origins["engine"], run["id"], len(fixture))
    status_only = any(row["baseline"]["status"] != row["candidate"]["status"] for row in rows)
    naive = status_only or any(row["baseline"]["body"] != row["candidate"]["body"] for row in rows)
    prediction = not report["passed"]
    found = find_expected(report, target) if target is not None else None
    case = {
        "case": name if not (timing and name == "CLEAN") else "CLEAN_TIMING",
        "actualPositive": target is not None,
        "timing": timing,
        "expectedDifference": None if target is None else {"endpoint": target[0], "category": target[1], "path": target[2]},
        "expectedDifferenceFound": found,
        "semantic": prediction, "statusOnly": status_only, "naiveJson": naive,
        "affectedRequests": report["regressedRequests"], "blockingRequests": report["blockingRequests"],
        "runId": run["id"], "baselineLatency": report["baselineLatency"], "candidateLatency": report["candidateLatency"],
    }
    write_json(destination / (case["case"] + ".json"), {"case": case, "report": report})
    print(f"CASE {case['case']}: expected={'REGRESSION' if target else 'CLEAN'} "
          f"semantic={'REGRESSION' if prediction else 'CLEAN'} matched={found}", flush=True)
    return case


def confusion(cases: list, prediction: str) -> dict:
    tp = sum(case["actualPositive"] and case[prediction] for case in cases)
    tn = sum(not case["actualPositive"] and not case[prediction] for case in cases)
    fp = sum(not case["actualPositive"] and case[prediction] for case in cases)
    fn = sum(case["actualPositive"] and not case[prediction] for case in cases)
    ratio = lambda numerator, denominator: numerator / denominator if denominator else None
    return {"tp": tp, "tn": tn, "fp": fp, "fn": fn, "recall": ratio(tp, tp + fn),
            "precision": ratio(tp, tp + fp), "falsePositiveRate": ratio(fp, fp + tn)}


def timing_stats(samples: list[float]) -> dict:
    ordered = sorted(samples)
    return {"samples": len(ordered), "medianMs": round(statistics.median(ordered), 3),
            "p95Ms": round(ordered[math.ceil(0.95 * len(ordered)) - 1], 3)}


def proxy_overhead(origins: dict, fixture: list, samples: int = 60) -> dict:
    session = create_session(origins["engine"])
    direct, proxied, overhead = [], [], []
    for i in range(samples):
        case = fixture[i % len(fixture)]
        # Alternate order to reduce systematic first/second-call temperature bias.
        if i % 2:
            prox = checked_request(origins["engine"], case, "/proxy", session)
            base = checked_request(origins["baseline"], case)
        else:
            base = checked_request(origins["baseline"], case)
            prox = checked_request(origins["engine"], case, "/proxy", session)
        direct.append(base)
        proxied.append(prox)
        overhead.append(prox - base)
    seal(origins["engine"], session)
    return {"direct": timing_stats(direct), "proxy": timing_stats(proxied),
            "pairedAddedLatency": timing_stats(overhead)}


def benchmark(origins: dict, fixture: list, max_requests: int, rules: dict) -> list:
    measured = []
    # A small workload compares sequential and bounded concurrent replay. A larger workload scales concurrency.
    workloads = [(100, [1, 4, 8])]
    if max_requests > 100:
        workloads.append((max_requests, [4, 8]))
    for count, concurrency_levels in workloads:
        workload = [fixture[i % len(fixture)] for i in range(count)]
        session, capture_ms = capture(origins["engine"], workload, 8)
        for concurrency in concurrency_levels:
            run, report = replay(origins["engine"], session, count, concurrency, rules)
            if not report["passed"]:
                raise RuntimeError("Clean performance workload had functional regressions")
            duration = run["durationMs"]
            rate = round(count * 1000 / duration, 2) if duration else None
            measured.append({
                "requests": count, "parallelism": concurrency, "captureWorkers": 8,
                "captureDurationMs": capture_ms, "captureRequestsPerSecond": round(count * 1000 / capture_ms, 2) if capture_ms else None,
                "replayDurationMs": duration, "replayPairsPerSecond": rate,
                "upstreamRequestsPerSecond": round(2 * count * 1000 / duration, 2) if duration else None,
                "baselineLatency": report["baselineLatency"], "candidateLatency": report["candidateLatency"],
            })
            print(f"BENCHMARK requests={count} concurrency={concurrency} pairs/s={rate}", flush=True)
    return measured


def hardware(compose: list, env: dict) -> dict:
    info = {"system": platform.platform(), "processor": platform.processor() or platform.machine(),
            "hostLogicalCpus": os.cpu_count(), "python": platform.python_version(),
            "docker": command(["docker", "info", "--format", "CPUs={{.NCPU}} memoryBytes={{.MemTotal}} OS={{.OperatingSystem}} version={{.ServerVersion}}"], capture=True)}
    containers = command(compose + ["ps", "-q"], capture=True, env=env).splitlines()
    if containers:
        result = subprocess.run(["docker", "stats", "--no-stream", "--format", "{{json .}}", *containers],
                                text=True, capture_output=True)
        if result.returncode == 0:
            try:
                info["containerMemorySnapshot"] = [
                    {"name": item.get("Name"), "memory": item.get("MemUsage")}
                    for line in result.stdout.splitlines() if line.strip() for item in [json.loads(line)]
                ]
            except ValueError:
                info["containerMemorySnapshot"] = None
    return info


def percent(value) -> str:
    return "N/A" if value is None else f"{value * 100:.1f}%"


def render(metrics: dict) -> str:
    lines = ["# ReplayGuard measured evaluation", "", f"Baseline revision: `{metrics['revision']}`", "",
             "## Environment", "", f"- {metrics['hardware']['system']}",
             f"- Processor: {metrics['hardware']['processor']}; host logical CPUs: {metrics['hardware']['hostLogicalCpus']}",
             f"- Docker: {metrics['hardware']['docker']}",
             "- Two independently seeded shop databases, one engine database; warmed HTTP services.",
             "- One independently selected mutation per case in a disposable candidate-only test build.", "",
             "## Functional detection (scenario level)", "",
             "| Comparator | TP | TN | FP | FN | Recall | Precision | False-positive rate |",
             "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for label, key in (("ReplayGuard semantic", "semantic"), ("Status only", "statusOnly"), ("Stored JSON string equality", "naiveJson")):
        m = metrics["functionalMetrics"][key]
        lines.append(f"| {label} | {m['tp']} | {m['tn']} | {m['fp']} | {m['fn']} | {percent(m['recall'])} | {percent(m['precision'])} | {percent(m['falsePositiveRate'])} |")
    lines += ["", "## Case-level outcomes", "", "| Case | Expected | Semantic | Expected difference found | Status only | Naive JSON |",
              "| --- | --- | --- | --- | --- | --- |"]
    for case in metrics["cases"]:
        verdict = lambda flag: "Regression" if flag else "Clean"
        found = "—" if case["expectedDifferenceFound"] is None else ("Yes" if case["expectedDifferenceFound"] else "No")
        lines.append(f"| {case['case']} | {verdict(case['actualPositive'])} | {verdict(case['semantic'])} | {found} | {verdict(case['statusOnly'])} | {verdict(case['naiveJson'])} |")
    timing = metrics["timingMetrics"]["semantic"]
    lines += ["", f"Timing controls: {timing['tp']} detected delayed case(s), {timing['fp']} clean timing false positive(s).",
              "Timing cases are excluded from the functional confusion matrix.", "",
              "## Measured replay throughput", "",
              "| Requests | Replay workers | Replay ms | Pairs/s | Upstream requests/s | Baseline median / p95 ms | Candidate median / p95 ms |",
              "| ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for b in metrics["benchmarks"]:
        base, cand = b["baselineLatency"], b["candidateLatency"]
        lines.append(f"| {b['requests']} | {b['parallelism']} | {b['replayDurationMs']} | {b['replayPairsPerSecond']} | {b['upstreamRequestsPerSecond']} | {base['medianMs']} / {base['p95Ms']} | {cand['medianMs']} / {cand['p95Ms']} |")
    overhead = metrics["proxyOverhead"]
    lines += ["", "## Proxy capture overhead", "",
              "| Measured latency | Median ms | p95 ms |", "| --- | ---: | ---: |"]
    for label, key in (("Direct", "direct"), ("Proxied", "proxy"), ("Paired added latency", "pairedAddedLatency")):
        stats = overhead[key]
        lines.append(f"| {label} ({stats['samples']} samples) | {stats['medianMs']} | {stats['p95Ms']} |")
    lines += ["", "## Capture workload throughput", "",
              "| Requests | Capture workers | Capture duration ms | Captured requests/s |",
              "| ---: | ---: | ---: | ---: |"]
    for count in sorted({b["requests"] for b in metrics["benchmarks"]}):
        b = next(item for item in metrics["benchmarks"] if item["requests"] == count)
        lines.append(f"| {count} | {b['captureWorkers']} | {b['captureDurationMs']} | {b['captureRequestsPerSecond']} |")
    memory = metrics["hardware"].get("containerMemorySnapshot")
    if memory:
        lines += ["", "## Container memory snapshot", "", "| Container | Memory usage / limit |", "| --- | --- |"]
        for row in memory:
            lines.append(f"| {row['name']} | {row['memory']} |")
    lines += ["", "HTTP timings include client and local Docker/network overhead. Replay throughput counts successful pairs; each pair sends two upstream requests. This is one local run, not a production capacity claim.", ""]
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--benchmark-requests", type=int, default=1000)
    parser.add_argument("--output", type=Path)
    opts = parser.parse_args()
    if not 100 <= opts.benchmark_requests <= 10000:
        parser.error("--benchmark-requests must be between 100 and 10000")
    output = opts.output.resolve() if opts.output else ROOT / "benchmark-results" / ("stage7-" + uuid.uuid4().hex[:12])
    output.mkdir(parents=True, exist_ok=False)
    reports = output / "cases"
    reports.mkdir()
    fixture = fixture_with_taxable_cart()
    functional_rules = {"ignorePaths": ["/requestId"], "unorderedArrayPaths": [""],
                        "numericTolerances": {}, "latencyMinIncreaseMs": 60000,
                        "latencyRatio": 2, "failAt": "MEDIUM", "maxBlockingRequests": 0}
    timing_rules = {**functional_rules, "latencyMinIncreaseMs": 250, "latencyRatio": 1.5}
    try:
        with tempfile.TemporaryDirectory(prefix="replayguard-evaluation-") as temp:
            scratch = Path(temp)
            source = scratch / "source"
            revision = archive_revision("HEAD", source)
            build(source, "shop-api,replayguard")
            baseline_jar = scratch / "baseline.jar"
            engine_jar = scratch / "engine.jar"
            shutil.copy2(jar_for(source, "shop-api"), baseline_jar)
            shutil.copy2(jar_for(source, "replayguard"), engine_jar)
            inject(source)
            build(source, "shop-api")
            candidate_jar = jar_for(source, "shop-api")
            with stack(baseline_jar, candidate_jar, engine_jar, revision) as (origins, compose, env):
                prepare_taxable_cart(origins["baseline"])
                prepare_taxable_cart(origins["candidate"])
                warm(origins, fixture)
                session, _ = capture(origins["engine"], fixture, 1)
                cases = [evaluate_case(origins, session, fixture, name, None, functional_rules, reports)
                         for name in CONTROLS]
                for name, endpoint, category, path in CASES:
                    if name == "SLOW_QUOTE":
                        continue
                    cases.append(evaluate_case(origins, session, fixture, name, (endpoint, category, path),
                                               functional_rules, reports))
                select(origins["candidate"], "CLEAN")
                warm(origins, fixture)
                # Evaluate a clean timing control and a known deliberate delay separately.
                cases.append(evaluate_case(origins, session, fixture, "CLEAN", None, timing_rules, reports, timing=True))
                slow = next(case for case in CASES if case[0] == "SLOW_QUOTE")
                cases.append(evaluate_case(origins, session, fixture, slow[0], slow[1:], timing_rules, reports, timing=True))
                select(origins["candidate"], "CLEAN")
                warm(origins, fixture)
                valid = [entry for entry in fixture if entry["expectedStatus"] == 200]
                overhead = proxy_overhead(origins, valid)
                benchmarks = benchmark(origins, valid, opts.benchmark_requests, functional_rules)
                machine = hardware(compose, env)
        functional = [case for case in cases if not case["timing"]]
        timing = [case for case in cases if case["timing"]]
        metrics = {"revision": revision, "hardware": machine, "fixtureRequests": len(fixture),
                   "cases": cases, "functionalMetrics": {key: confusion(functional, key) for key in ("semantic", "statusOnly", "naiveJson")},
                   "timingMetrics": {key: confusion(timing, key) for key in ("semantic", "statusOnly", "naiveJson")},
                   "proxyOverhead": overhead, "benchmarks": benchmarks}
        write_json(output / "metrics.json", metrics)
        summary = render(metrics)
        (output / "summary.md").write_text(summary, encoding="utf-8")
        (ROOT / "docs" / "evaluation-results.md").write_text(summary, encoding="utf-8")
        print(summary)
        print("Results:", output)
        # Evidence is saved even if a known case misses or a clean functional control fails.
        functional_correct = all(case["semantic"] == case["actualPositive"] and
                                 (not case["actualPositive"] or case["expectedDifferenceFound"])
                                 for case in functional)
        delay_detected = any(case["actualPositive"] and case["semantic"] and case["expectedDifferenceFound"]
                             for case in timing)
        if not functional_correct or not delay_detected:
            print("STAGE7_EVALUATION=COMPLETED QUALITY=FAIL")
            return 1
        print("STAGE7_EVALUATION=PASS")
        return 0
    except Exception as error:
        print(f"STAGE7_EVALUATION=ERROR {error}", file=sys.stderr)
        print("Partial results:", output, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
