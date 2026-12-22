"""Local-only authenticated stress and abuse-resistance checks on synthetic targets."""
from __future__ import annotations

import argparse
from collections import Counter
import csv
import http.client
import json
import os
import platform
import re
import secrets
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

from run_regression import ROOT, HTTP, build, command, jar_for, write_json

ROUTES = (("/api/v1/catalog", 200), ("/api/v1/catalog/BK001", 200),
          ("/api/v1/catalog/BK404", 404), ("/api/v1/availability/BK001", 200))
WORKERS = (1, 4, 8, 16)
RULES = {"failAt": "HIGH", "maxBlockingRequests": 0, "latencyMinIncreaseMs": 1000000,
         "latencyRatio": 2}
HEADER = "X-ReplayGuard-Key"


def require(condition, label):
    if not condition:
        raise RuntimeError(label)


class Client:
    def __init__(self, address, key):
        require(re.fullmatch(r"127\.0\.0\.1:[0-9]+", address), "Expected loopback engine")
        self.address = address
        self.origin = "http://" + address
        self.key = key

    def call(self, method, path, *, body=None, raw=None, session=None, key=True,
             expected=200, timeout=30, accept="application/json"):
        require(path.startswith("/") and not path.startswith("//"), "Expected local route")
        headers = {"Accept": accept}
        if key is True:
            headers[HEADER] = self.key
        elif isinstance(key, str):
            headers[HEADER] = key
        if session is not None:
            headers["X-Recording-Session"] = session
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        if data is not None:
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(self.origin + path, data=data, headers=headers, method=method)
        try:
            response = HTTP.open(req, timeout=timeout)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            raw = response.read(64 * 1024 * 1024 + 1)
            require(len(raw) <= 64 * 1024 * 1024, "Response exceeds runner limit")
            require(response.status == expected, f"{method} {path.split('?')[0]}: HTTP {response.status}, expected {expected}")
            return raw, dict(response.headers.items())

    def json(self, method, path, **kwargs):
        raw, _ = self.call(method, path, **kwargs)
        return json.loads(raw)

    def session(self):
        return self.json("POST", "/recordings/sessions", expected=201)["id"]

    def seal(self, session):
        self.call("POST", f"/recordings/sessions/{session}/seal", expected=204)

    def capture(self, session, path, expected):
        raw, headers = self.call("GET", "/proxy" + path, session=session, expected=expected)
        require(any(k.lower() == "x-recording-id" for k in headers), "Missing recording ID")
        return json.loads(raw)

    def replay(self, session, workers):
        return self.json("POST", "/replays", body={"sessionId": session, "parallelism": workers},
                         expected=201, timeout=600)

    def report(self, replay):
        return self.json("POST", f"/replays/{replay['id']}/report", body=RULES, timeout=180)

    def duplicate_key(self):
        host, port = self.address.split(":")
        with_connection = http.client.HTTPConnection(host, int(port), timeout=30)
        try:
            with_connection.putrequest("POST", "/recordings/sessions")
            with_connection.putheader(HEADER, self.key)
            with_connection.putheader(HEADER, self.key)
            with_connection.putheader("Content-Length", "0")
            with_connection.endheaders()
            response = with_connection.getresponse()
            require(response.status == 401, "Duplicate control key was accepted")
            response.read()
        finally:
            with_connection.close()


def security_checks(client, output):
    checks = []
    def passed(label):
        checks.append(label)
        print("SECURITY_CHECK=PASS", label, flush=True)

    for provided in (False, "0" * 64 if client.key != "0" * 64 else "1" * 64):
        client.call("POST", "/recordings/sessions", key=provided, expected=401)
    client.duplicate_key()
    passed("missing_wrong_duplicate_control_key")
    session = client.session()
    client.call("GET", f"/recordings/sessions/{session}", key=False, expected=401)
    client.call("GET", "/proxy/api/v1/catalog", session=session, key=False, expected=401)
    client.call("POST", "/replays", key=False, body={"sessionId": session, "parallelism": 1}, expected=401)
    passed("recording_capture_replay_require_key")
    for method, path in (("GET", "/products"), ("GET", "/api/v1/catalog/BK002"),
                         ("POST", "/api/v1/catalog")):
        client.call(method, "/proxy" + path, session=session, expected=403)
    passed("exact_route_and_method_allowlist")
    client.call("GET", "/proxy/api/v1/catalog", session=session, raw=b"x" * 65537, expected=413)
    client.call("GET", "/proxy/api/v1/catalog", session=session, raw=b"{}", expected=400)
    passed("request_size_and_get_body_limits")
    probe = client.capture(session, "/api/v1/security-probe", 200)
    require(probe == {"controlKeyForwarded": False}, "Control key forwarded to capture target")
    secret = "synthetic-stage11-" + secrets.token_hex(10)
    client.capture(session, "/api/v1/catalog?token=" + secret, 200)
    records = client.json("GET", f"/recordings/sessions/{session}")
    encoded = json.dumps(records)
    require(len(records) == 2, "Unexpected persisted captures")
    require(secret not in encoded and client.key not in encoded and "[REDACTED]" in encoded,
            "Credential visible in recording or expected mask missing")
    require(sum(not r["replayable"] for r in records) == 1, "Unsafe query marked replayable")
    passed("query_redaction_and_key_not_persisted")
    client.seal(session)
    client.call("GET", "/proxy/api/v1/catalog", session=session, expected=409)
    client.call("POST", "/replays", body={"sessionId": session, "parallelism": 17}, expected=400)
    passed("sealed_session_and_worker_bounds")
    replay = client.replay(session, 1)
    require(replay["state"] == "COMPLETE" and replay["total"] == 2
            and replay["successful"] == 1 and replay["skipped"] == 1 and replay["failed"] == 0,
            "Security replay counts mismatch")
    report_path = f"/replays/{replay['id']}/report"
    client.call("POST", report_path, key=False, body=RULES, expected=401)
    _, headers = client.call("POST", report_path, body=RULES)
    require(any(k.lower() == "cache-control" and "no-store" in v for k,v in headers.items()),
            "Authenticated report lacks no-store")
    results = client.json("GET", f"/replays/{replay['id']}/results")
    probe_result = next(r for r in results if r["path"] == "/api/v1/security-probe")
    for side in ("baseline", "candidate"):
        require(json.loads(probe_result[side]["body"]) == {"controlKeyForwarded": False},
                "Control key forwarded during replay")
    require(client.key not in json.dumps(results), "Control key visible in replay results")
    passed("report_authentication_no_cache_and_key_not_forwarded")
    write_json(output / "security-results.json", {"passed": True, "checks": checks,
                                                "syntheticOnly": True})
    print("STAGE11_SECURITY=PASS", flush=True)


def capture_session(client, count):
    session = client.session()
    start = time.perf_counter()
    for index in range(count):
        path, expected = ROUTES[index % len(ROUTES)]
        client.capture(session, path, expected)
    elapsed = time.perf_counter() - start
    client.seal(session)
    return session, elapsed


def checked_report(client, session, workers, count, diagnostics=None):
    started = time.perf_counter()
    replay = client.replay(session, workers)
    wall = time.perf_counter() - started
    complete = (replay["state"] == "COMPLETE" and replay["total"] == count
                and replay["successful"] == count and replay["failed"] == 0
                and replay["skipped"] == 0)
    if not complete:
        print("REPLAY_INTEGRITY_FAILURE", json.dumps(replay), flush=True)
        failures = Counter()
        after = 0
        try:
            while True:
                rows = client.json("GET", f"/replays/{replay['id']}/results?after={after}&limit=250")
                if not rows:
                    break
                for row in rows:
                    if row["skipReason"]:
                        failures["skip:" + row["skipReason"]] += 1
                    for side in ("baseline", "candidate"):
                        outcome = row.get(side)
                        if outcome and outcome.get("failure"):
                            failures[side + ":" + outcome["failure"]] += 1
                after = rows[-1]["sequence"]
                if len(rows) < 250:
                    break
        except Exception as error:
            print("REPLAY_DIAGNOSTIC_ERROR", type(error).__name__, flush=True)
        result = {"expected": count, "run": replay, "failures": dict(failures)}
        print("REPLAY_FAILURE_COUNTS", json.dumps(result["failures"]), flush=True)
        if diagnostics is not None:
            write_json(diagnostics / f"failed-replay-{replay['id']}.json", result)
        raise RuntimeError(f"Replay integrity failed for {workers} workers; see counts above")
    report = client.report(replay)
    if not (report["passed"] and report["regressedRequests"] == 0
            and report["blockingRequests"] == 0 and report["comparisonFailures"] == 0):
        if diagnostics is not None:
            write_json(diagnostics / f"failed-report-{replay['id']}.json", report)
        raise RuntimeError(f"Functional gate failed for {workers} workers")
    return replay, wall, report


def benchmark(client, output, count, trials):
    warmup, _ = capture_session(client, 20)
    checked_report(client, warmup, 4, 20, output)
    session, capture_seconds = capture_session(client, count)
    rows = []
    for trial in range(1, trials + 1):
        # Alternate order to reduce the effect of progressive warm-up on comparisons.
        order = WORKERS if trial % 2 else tuple(reversed(WORKERS))
        for workers in order:
            replay, wall, report = checked_report(client, session, workers, count, output)
            row = {"trial": trial, "workers": workers, "pairs": count,
                   "engineDurationMs": replay["durationMs"], "wallSeconds": round(wall, 3),
                   "pairsPerSecond": round(count / wall, 3),
                   "upstreamRequestsPerSecond": round(2 * count / wall, 3),
                   "baselineMedianMs": report["baselineLatency"]["medianMs"],
                   "baselineP95Ms": report["baselineLatency"]["p95Ms"],
                   "candidateMedianMs": report["candidateLatency"]["medianMs"],
                   "candidateP95Ms": report["candidateLatency"]["p95Ms"]}
            rows.append(row)
            write_json(output / f"workers-{workers}-trial-{trial}.json", report)
            print(f"BENCHMARK trial={trial} workers={workers} pairs={count} "
                  f"pairs_per_second={row['pairsPerSecond']:.3f} gate=PASS", flush=True)
    medians = {str(w): round(statistics.median(r["pairsPerSecond"] for r in rows if r["workers"]==w), 3)
               for w in WORKERS}
    data = {"syntheticOnly": True, "platform": platform.system(), "architecture": platform.machine(),
            "logicalCpuCount": os.cpu_count(), "pairsPerTrial": count, "trialsPerWorkerCount": trials,
            "captureSeconds": round(capture_seconds,3), "captureRequestsPerSecond": round(count/capture_seconds,3),
            "medianPairsPerSecond": medians, "speedupVsOneWorker":
                {str(w): round(medians[str(w)]/medians["1"],3) for w in WORKERS}, "runs": rows}
    write_json(output / "benchmark.json", data)
    with (output / "benchmark.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    print("STAGE11_LOAD=PASS", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--requests", type=int, default=1000)
    parser.add_argument("--trials", type=int, default=2)
    parser.add_argument("--output", type=Path,
                        default=ROOT / "reports" / ("stage11-" + uuid.uuid4().hex[:12]))
    args = parser.parse_args()
    require(100 <= args.requests <= 2500 and 1 <= args.trials <= 3, "Choose 100–2500 requests and 1–3 trials")
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=False)
    build(ROOT, "replayguard")
    engine_jar = jar_for(ROOT, "replayguard")
    project = "rgharden" + uuid.uuid4().hex
    key = secrets.token_hex(32)
    env = dict(os.environ, RG_API_KEY=key, RG_ENGINE_JAR=str(engine_jar),
               LIBRARY_CANDIDATE_VARIANT="clean", RG_DB_PASSWORD=secrets.token_hex(16),
               STAGE11_MAX_REQUESTS=str(args.requests))
    compose = ["docker", "compose", "-p", project, "-f", str(ROOT / "compose.stage10.yaml"),
               "-f", str(ROOT / "compose.stage11.yaml")]
    try:
        command(compose + ["up", "-d", "--wait", "--wait-timeout", "240"], env=env)
        address = command(compose + ["port", "engine", "8080"], env=env, capture=True)
        client = Client(address, key)
        security_checks(client, output)
        benchmark(client, output, args.requests, args.trials)
    except Exception:
        print("ENGINE_LOG_TAIL", flush=True)
        subprocess.run(compose + ["logs", "--tail", "60", "engine"], cwd=ROOT, env=env)
        print("Diagnostics:", output, flush=True)
        raise
    finally:
        command(compose + ["down", "--volumes"], env=env)
    print("Reports:", output)
    print("STAGE11_HARDENING=PASS")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("STAGE11_HARDENING=FAIL", error, file=sys.stderr)
        sys.exit(1)
