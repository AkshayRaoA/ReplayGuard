"""Verify ReplayGuard against an independent Python API, using disposable Compose stacks."""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import uuid
from pathlib import Path

from run_regression import ROOT, build, command, expect_json, jar_for, request, write_json

ROUTES = [
    ("/api/v1/catalog", 200),
    ("/api/v1/catalog/BK001", 200),
    ("/api/v1/catalog/BK404", 404),
    ("/api/v1/availability/BK001", 200),
]
RULES = {"failAt": "HIGH", "maxBlockingRequests": 0, "latencyMinIncreaseMs": 1000000,
         "latencyRatio": 2}
SECRET = "synthetic-stage10-secret"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def verify_variant(engine_jar: Path, variant: str, output: Path) -> dict:
    output.mkdir(parents=True, exist_ok=False)
    project = "rgext" + uuid.uuid4().hex
    env = dict(os.environ, RG_ENGINE_JAR=str(engine_jar.resolve()),
               LIBRARY_CANDIDATE_VARIANT=variant, RG_DB_PASSWORD=uuid.uuid4().hex)
    compose = ["docker", "compose", "-p", project, "-f", str(ROOT / "compose.stage10.yaml")]
    try:
        command(compose + ["up", "-d", "--wait", "--wait-timeout", "240"], env=env)
        address = command(compose + ["port", "engine", "8080"], env=env, capture=True)
        require(re.fullmatch(r"127\.0\.0\.1:[0-9]+", address), "Engine port is not loopback")
        origin = "http://" + address
        session = expect_json(origin, "POST", "/recordings/sessions", 201)["id"]

        for method, path in [("GET", "/products"), ("GET", "/api/v1/catalog/BK002"),
                             ("POST", "/api/v1/catalog")]:
            status, _, _ = request(origin, method, "/proxy" + path, session=session)
            require(status == 403, f"Unapproved route unexpectedly returned {status}: {method} {path}")

        for path, expected in ROUTES + [("/api/v1/catalog?token=" + SECRET, 200)]:
            status, headers, _ = request(origin, "GET", "/proxy" + path, session=session)
            require(status == expected and any(k.lower() == "x-recording-id" for k in headers),
                    f"Capture failed on {path.split('?')[0]}: {status}")
        recordings = expect_json(origin, "GET", f"/recordings/sessions/{session}", 200)
        require(len(recordings) == 5, "Rejected requests were persisted or captures went missing")
        require(SECRET not in json.dumps(recordings), "Synthetic credential persisted in capture data")
        require(sum(not x["replayable"] for x in recordings) == 1, "Redacted query was not excluded")
        require(request(origin, "POST", f"/recordings/sessions/{session}/seal")[0] == 204,
                "Could not seal recording session")

        replay = expect_json(origin, "POST", "/replays", 201, {"sessionId": session, "parallelism": 4},
                             timeout=120)
        require(replay["state"] == "COMPLETE" and replay["total"] == 5
                and replay["successful"] == 4 and replay["failed"] == 0 and replay["skipped"] == 1,
                "Unexpected replay counters")
        report_url = f"/replays/{replay['id']}/report"
        report = expect_json(origin, "POST", report_url, 200, RULES)
        write_json(output / "regression.json", report)
        status, _, markdown = request(origin, "POST", report_url + "/markdown", RULES, accept="text/markdown")
        require(status == 200, "Markdown report failed")
        (output / "regression.md").write_bytes(markdown)
        write_json(output / "execution.json", replay)

        mutated = variant == "availability-regression"
        require(report["passed"] is (not mutated), "Unexpected gate verdict")
        require(report["blockingRequests"] == int(mutated), "Unexpected blocking count")
        require(report["regressedRequests"] == int(mutated), "Unexpected affected count")
        require(report["comparisonFailures"] == 0, "Comparison failure")
        if mutated:
            matches = [d for f in report["findings"] if f["path"] == "/api/v1/availability/BK001"
                       for d in f["assessment"]["differences"] if d["path"] == "/availableCopies"
                       and d["severity"] == "HIGH" and d["category"] == "VALUE_CHANGED"
                       and d["baseline"]["json"] == "4" and d["candidate"]["json"] == "0"]
            require(len(matches) == 1, "Exact availability regression not found")
        print(f"EXTERNAL_API_{variant.upper().replace('-', '_')}=PASS "
              f"gate={'PASS' if report['passed'] else 'FAIL'} successful=4 skipped=1 "
              f"blocking={report['blockingRequests']}", flush=True)
        return report
    except Exception:
        subprocess.run(compose + ["logs", "--tail", "35", "engine"], cwd=ROOT, env=env)
        raise
    finally:
        command(compose + ["down", "--volumes"], env=env)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path,
                        default=ROOT / "reports" / ("stage10-" + uuid.uuid4().hex[:12]))
    args = parser.parse_args()
    output = args.output.resolve()
    if output.exists():
        raise FileExistsError(output)
    build(ROOT, "replayguard")
    engine = jar_for(ROOT, "replayguard")
    verify_variant(engine, "clean", output / "clean")
    verify_variant(engine, "availability-regression", output / "regression")
    print("Reports:", output)
    print("STAGE10_EXTERNAL_API=PASS")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("STAGE10_EXTERNAL_API=FAIL", error, file=sys.stderr)
        sys.exit(1)
