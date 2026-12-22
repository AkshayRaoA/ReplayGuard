# Stage 11: bounded security checks and load benchmarking

## Optional control-plane authentication

Set `RG_API_KEY` to a randomly generated 64-character hexadecimal key (32 random bytes). When set, every engine HTTP request requires exactly one `X-ReplayGuard-Key` header with that exact value. Missing, incorrect, or duplicate values receive HTTP 401 before endpoint logic is invoked; malformed configured keys fail startup. Authenticated responses receive Cache-Control: no-store. Comparison uses a fixed-length key format and MessageDigest.isEqual.

The setting is opt-in so existing local shop and external-API workflows remain compatible. Leaving it empty disables authentication. Do not expose an unauthenticated engine to an untrusted network.

This is a single-operator control-plane key, not multi-user authorization, TLS, rate limiting, credential rotation, or a production security audit. For remote deployment use HTTPS, a private network and a trusted authentication gateway; only expose necessary endpoints. Rotate the key by changing configuration and restarting the engine. Avoid logging request headers and store keys through your deployment secret mechanism. Do not commit real keys. The key is independent of upstream test bearer credentials; the proxy constructs upstream headers rather than forwarding the control key. The dashboard remains a local-file viewer and does not need the key.

## Run security and load verification

Start Docker Desktop and run from the repository root:

```powershell
python .\scripts\verify_stage11.py --requests 1000 --trials 2
```

The script automatically generates a fresh disposable key and database password, starts a uniquely named Compose project using the Stage 10 Python API in clean mode, and publishes only the engine on a random loopback port. It does not touch any existing environments. All temporary services and their data are removed in cleanup.

Security assertions include:
- Rejection of missing, incorrect and duplicate control keys.
- Authentication required on capture, replay, recorded data and report operations.
- Unapproved route and write method rejection.
- Oversized requests and GET bodies rejected.
- Sensitive query values masked and excluded from replay.
- Control key absent from upstream probe responses, recorded data and paired replay outcomes.
- Sealed sessions reject new captures; invalid worker counts are rejected.
- Authenticated responses use no-store.

No real credentials or customer records are used. The probe reports header presence only; it never echoes the key.

## Benchmark methodology

Four fixed safe library routes (including one valid HTTP 404) are captured into one sealed session. After a separate 20-pair warm-up, replay uses 1, 4, 8 and 16 workers, with a default of 1,000 pairs per trial and two trials per worker count. Trial order alternates. Each run must complete with exactly the configured number of successful pairs, zero failed/skipped pairs and zero functional regressions. Latency regression thresholds are deliberately relaxed so fluctuating timings cannot mask the functional benchmark.

Reported values:
- Capture rate in requests/second.
- Replay wall-clock throughput in request pairs/second and upstream HTTP exchanges/second.
- Persisted engine replay duration, median and p95 upstream response timings.
- Median replay throughput by worker count and speedup relative to one worker.

The engine timing includes orchestration and persistence, while wall time additionally includes the runner HTTP round trip. A pair is two upstream requests, not two unique user requests. The benchmark runs sequential trials on a dedicated disposable synthetic stack; it is not a production capacity claim or a concurrent multi-user test. Host logical CPU count describes the Python host, not the Docker VM allocation. Local machine, JVM warm-up, resource contention and Docker settings affect results.

The `reports/stage11-...` output contains `security-results.json`, `benchmark.json`, `benchmark.csv`, and one Stage 9-compatible JSON report per trial. The CI workflow runs a smaller 200-pair, one-trial-per-worker smoke test, whose results should not be substituted for the repeated local benchmark.

A successful run prints `STAGE11_HARDENING=PASS`. Claims about security and throughput must be based on completed runs, not on expected test results.
