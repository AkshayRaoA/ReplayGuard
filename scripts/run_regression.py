"""Build two revisions and run an isolated synthetic regression gate with Docker."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
MAVEN_IMAGE = "maven:3.9.11-eclipse-temurin-21"
SEED = Path("shop-api/src/main/resources/db/migration/V2__synthetic_catalog.sql")


def command(args: list[str], cwd: Path = ROOT, env: dict | None = None, capture: bool = False) -> str:
    result = subprocess.run(args, cwd=cwd, env=env, check=True, text=True,
                            stdout=subprocess.PIPE if capture else None)
    return result.stdout.strip() if capture else ""


def archive_revision(ref: str, destination: Path) -> str:
    commit = command(["git", "rev-parse", "--verify", "--end-of-options", ref + "^{commit}"], capture=True)
    destination.mkdir(parents=True, exist_ok=False)
    archive = destination.parent / (destination.name + ".zip")
    command(["git", "archive", "--format=zip", "--output", str(archive), commit])
    with ZipFile(archive) as bundle:
        bundle.extractall(destination)
    archive.unlink()
    return commit


def jar_for(source: Path, module: str) -> Path:
    candidates = []
    for jar in sorted((source / module / "target").glob("*.jar")):
        with ZipFile(jar) as bundle:
            if any(name.startswith("BOOT-INF/classes/") for name in bundle.namelist()):
                candidates.append(jar)
    if len(candidates) != 1:
        raise RuntimeError(f"Expected one executable JAR for {module}; found {len(candidates)}")
    return candidates[0].resolve()


def build(source: Path, modules: str) -> None:
    source = source.resolve()
    if "," in str(source):
        raise ValueError("Docker bind source path cannot contain commas")

    args = ["docker", "run", "--rm", "--mount",
            f"type=bind,source={source},target=/work"]

    maven = ["mvn", "--batch-mode"]

    if sys.platform.startswith("linux"):
        # Match host ownership for safe temporary-directory cleanup.
        cache = Path.home() / ".cache" / "replayguard" / "maven"
        cache.mkdir(parents=True, exist_ok=True)

        if "," in str(cache):
            raise ValueError("Docker bind cache path cannot contain commas")

        args += [
            "--user", f"{os.getuid()}:{os.getgid()}",
            "--env", "HOME=/tmp",
            "--env", "MAVEN_CONFIG=/maven-cache",
            "--env", "MAVEN_OPTS=-Duser.home=/tmp",
            "--mount", f"type=bind,source={cache},target=/maven-cache"
        ]

        maven += ["-Dmaven.repo.local=/maven-cache/repository"]

    else:
        command(["docker", "volume", "create",
                 "replayguard-maven-cache"], capture=True)

        args += [
            "--mount",
            "type=volume,source=replayguard-maven-cache,target=/root/.m2"
        ]

    command(
        args + ["--workdir", "/work", MAVEN_IMAGE]
        + maven
        + ["-pl", modules, "-am", "-DskipTests", "clean", "package"]
    )

def identical_seed(baseline: Path, candidate: Path) -> None:
    if (baseline / SEED).read_text(encoding="utf-8") != (candidate / SEED).read_text(encoding="utf-8"):
        raise RuntimeError("Synthetic seed differs between revisions; use equivalent fixture data.")


def read_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path: Path, data) -> None:
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def request(origin: str, method: str, path: str, body=None, session: str | None = None,
            timeout: float = 30.0, accept: str = "application/json") -> tuple[int, dict, bytes]:
    if not path.startswith("/") or path.startswith("//"):
        raise ValueError("Expected a local API path")
    headers = {"Accept": accept}
    data = None
    if body is not None:
        data = json.dumps(body, separators=(",", ":")).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if session:
        headers["X-Recording-Session"] = session
    req = urllib.request.Request(origin + path, data=data, headers=headers, method=method)
    try:
        response = HTTP.open(req, timeout=timeout)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        raw = response.read(64 * 1024 * 1024 + 1)
        if len(raw) > 64 * 1024 * 1024:
            raise RuntimeError("API response exceeds runner limit")
        return response.code, dict(response.headers.items()), raw


def expect_json(origin: str, method: str, path: str, expected: int, body=None,
                timeout: float = 30.0):
    status, _, raw = request(origin, method, path, body, timeout=timeout)
    if status != expected:
        raise RuntimeError(f"{method} {path} returned HTTP {status}, expected {expected}")
    return json.loads(raw)


def validate_fixture(fixture: list) -> None:
    if not isinstance(fixture, list) or not 1 <= len(fixture) <= 10000:
        raise ValueError("Fixture must have 1–10000 requests")
    for entry in fixture:
        method = entry["method"]
        path = entry["path"]
        if not isinstance(path, str) or not path.startswith("/") or path.startswith("//"):
            raise ValueError("Invalid fixture path")
        if method != "GET" and not (method == "POST" and path == "/cart/price"):
            raise ValueError("Fixture contains a state-changing endpoint")
        if method == "GET" and entry.get("body") is not None:
            raise ValueError("GET fixture must not have a body")
        if type(entry["expectedStatus"]) is not int or not 100 <= entry["expectedStatus"] <= 599:
            raise ValueError("Invalid expected HTTP status")


def run_suite(baseline_jar: Path, candidate_jar: Path, engine_jar: Path, baseline_id: str,
              candidate_id: str, fixture: list, rules: dict, parallelism: int, output: Path) -> dict:
    validate_fixture(fixture)
    if not 1 <= parallelism <= 16:
        raise ValueError("Parallelism must be 1–16")
    for label in (baseline_id, candidate_id):
        if not re.fullmatch(r"[A-Za-z0-9._-]{1,128}", label):
            raise ValueError("Invalid revision identifier")
    for jar in (baseline_jar, candidate_jar, engine_jar):
        if not jar.is_file():
            raise FileNotFoundError(jar)
    output.mkdir(parents=True, exist_ok=False)
    project = "rgci" + uuid.uuid4().hex
    env = os.environ.copy()
    env.update({
        "SHOP_DB_PASSWORD": uuid.uuid4().hex, "RG_DB_PASSWORD": uuid.uuid4().hex,
        "RG_BASELINE_JAR": str(baseline_jar.resolve()), "RG_CANDIDATE_JAR": str(candidate_jar.resolve()),
        "RG_ENGINE_JAR": str(engine_jar.resolve()), "RG_BASELINE_ID": baseline_id,
        "RG_CANDIDATE_ID": candidate_id, "RG_REPLAY_MAX_REQUESTS": "10000",
    })
    compose = ["docker", "compose", "-p", project, "-f", str(ROOT / "compose.yaml")]
    started = time.perf_counter()
    execution = {"gatePassed": False, "state": "ERROR", "baselineId": baseline_id, "candidateId": candidate_id}
    try:
        command(compose + ["up", "-d", "--wait", "--wait-timeout", "240"], env=env)
        address = command(compose + ["port", "engine", "8080"], env=env, capture=True)
        if not re.fullmatch(r"127\.0\.0\.1:[0-9]+", address):
            raise RuntimeError("Engine port is not bound to loopback")
        origin = "http://" + address
        session = expect_json(origin, "POST", "/recordings/sessions", 201)["id"]
        capture_start = time.perf_counter()
        for index, entry in enumerate(fixture, 1):
            status, headers, _ = request(origin, entry["method"], "/proxy" + entry["path"],
                                         entry.get("body"), session)
            if status != entry["expectedStatus"] or not any(k.lower() == "x-recording-id" for k in headers):
                raise RuntimeError(f"Fixture case {index} failed baseline capture (HTTP {status})")
        capture_ms = round((time.perf_counter() - capture_start) * 1000)
        status, _, _ = request(origin, "POST", f"/recordings/sessions/{session}/seal")
        if status != 204:
            raise RuntimeError(f"Session sealing failed (HTTP {status})")

        replay = expect_json(origin, "POST", "/replays", 201,
                             {"sessionId": session, "parallelism": parallelism},
                             timeout=max(120, len(fixture) * 12 / parallelism + 60))
        run_id = replay["id"]
        report = expect_json(origin, "POST", f"/replays/{run_id}/report", 200, rules, timeout=180)
        write_json(output / "regression.json", report)
        status, _, markdown = request(origin, "POST", f"/replays/{run_id}/report/markdown", rules, timeout=180, accept="text/markdown")
        if status != 200:
            raise RuntimeError(f"Markdown report returned HTTP {status}")
        (output / "regression.md").write_bytes(markdown)

        complete = (replay["state"] == "COMPLETE" and replay["total"] == len(fixture)
                    and replay["successful"] == len(fixture) and replay["skipped"] == 0)
        passed = report["passed"] is True and complete
        execution.update({"gatePassed": passed, "state": "PASS" if passed else "FAIL",
                          "sessionId": session, "runId": run_id, "fixtureRequests": len(fixture),
                          "captureDurationMs": capture_ms, "replayDurationMs": replay["durationMs"],
                          "successful": replay["successful"], "failed": replay["failed"],
                          "skipped": replay["skipped"], "regressedRequests": report["regressedRequests"],
                          "blockingRequests": report["blockingRequests"]})
        print(f"REGRESSION_GATE={execution['state']} total={len(fixture)} "
              f"affected={report['regressedRequests']} blocking={report['blockingRequests']}", flush=True)
    except Exception as error:
        execution["errorType"] = type(error).__name__
        # The application logs are for local diagnostics. They are not automatically published.
        subprocess.run(compose + ["logs", "--tail", "40", "engine", "baseline", "candidate"], env=env, cwd=ROOT)
        raise
    finally:
        # This project was created with a fresh random name. Its data is synthetic and disposable.
        cleanup = subprocess.run(compose + ["down", "--volumes"], env=env, cwd=ROOT)
        execution["cleanupPassed"] = cleanup.returncode == 0
        if cleanup.returncode:
            execution["gatePassed"] = False
            execution["state"] = "ERROR"
            print(f"Cleanup failed for disposable project {project}", file=sys.stderr)
        execution["wallDurationMs"] = round((time.perf_counter() - started) * 1000)
        write_json(output / "execution.json", execution)
    return execution


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline-ref", default="HEAD", help="Git revision from which the baseline shop is built")
    parser.add_argument("--candidate-source", type=Path, default=ROOT, help="Source tree for the candidate shop")
    parser.add_argument("--candidate-id", help="Revision or controlled variant label")
    parser.add_argument("--parallelism", type=int, default=4)
    parser.add_argument("--fixture", type=Path, default=ROOT / "fixtures" / "traffic.json")
    parser.add_argument("--rules", type=Path, default=ROOT / "fixtures" / "comparison-rules.json")
    parser.add_argument("--output", type=Path, required=True)
    opts = parser.parse_args()
    try:
        output = opts.output.resolve()
        if output.exists():
            raise FileExistsError(output)
        candidate = opts.candidate_source.resolve()
        fixture, rules = read_json(opts.fixture), read_json(opts.rules)
        validate_fixture(fixture)
        with tempfile.TemporaryDirectory(prefix="replayguard-build-") as temporary:
            baseline = Path(temporary) / "baseline"
            baseline_id = archive_revision(opts.baseline_ref, baseline)
            identical_seed(baseline, candidate)
            candidate_id = opts.candidate_id
            if candidate_id is None:
                if candidate != ROOT:
                    raise ValueError("--candidate-id is required for an alternate candidate source")
                candidate_id = command(["git", "rev-parse", "HEAD"], capture=True)
                if command(["git", "status", "--porcelain"], capture=True):
                    candidate_id += "-worktree"
            build(baseline, "shop-api")
            if candidate == ROOT:
                build(ROOT, "shop-api,replayguard")
            else:
                build(candidate, "shop-api")
                build(ROOT, "replayguard")
            result = run_suite(jar_for(baseline, "shop-api"), jar_for(candidate, "shop-api"),
                               jar_for(ROOT, "replayguard"), baseline_id, candidate_id,
                               fixture, rules, opts.parallelism, output)
            return 0 if result["gatePassed"] else (1 if result["state"] == "FAIL" else 2)
    except (OSError, ValueError, RuntimeError, subprocess.CalledProcessError, KeyError) as error:
        print(f"REGRESSION_GATE=ERROR {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
