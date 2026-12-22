# Integrating another API

ReplayGuard's original policy supports the bundled Java shop. Stage 10 adds an opt-in policy for independent HTTP JSON APIs with explicit operator-selected read-only routes.

## Configure the engine

Set `RG_READ_ONLY_ROUTES` to a comma-separated list of exact GET paths, e.g.:

```text
RG_READ_ONLY_ROUTES=/api/v1/catalog,/api/v1/catalog/BK001,/api/v1/availability/BK001
```

Configure `RG_UPSTREAM`, `RG_BASELINE`, and `RG_CANDIDATE` to fixed test origins. Existing destination checks and disabled redirects still apply. The new setting replaces the built-in shop allowlist; leave it blank to retain the original behavior. Only GET is supported in this mode. Each path is at most 256 ASCII characters with 1–8 nonempty segments using letters, digits, underscore and hyphen. No wildcard, relative path, dot segment, query, percent escape, or arbitrary destination is allowed. Duplicate entries and empty list elements are rejected at startup.

The operator must confirm that each listed GET endpoint is truly read-only and that URLs do not contain private identifiers. Use dedicated disposable test targets. Query sanitization still retains only numeric page/limit/offset parameters and marks all other captures non-replayable. Proxy capture forwards the original request to the configured test target, even when it masks that query for storage. In particular it does not make production capture safe for arbitrary secrets or personally identifying data. No automatic discovery or public-network scanning is implemented.

## Independent Python API example

The example in `integrations/library-api/server.py` is a separately implemented synthetic Python service, not a third-party production application. It has library catalog and availability endpoints; its two versions run in separate containers. ReplayGuard is not coupled to the service's language, code, or domain. There is no dependence on a public internet API, customer data or external uptime.

From the repository root in PowerShell with Docker Desktop running:

```powershell
python .\scripts\verify_stage10.py
```

The script builds the engine and runs two disposable Compose projects. Each starts baseline, candidate and ReplayGuard's independent PostgreSQL database. Only the engine publishes a loopback port. The route policy tests reject a shop route, an unapproved library route and a POST on an approved GET route. A synthetic credential query is masked in the stored recording and is never replayed. Both runs have five captures, four successful replay pairs and one deliberate skip.

Expected clean gate: PASS, zero blocking changes. Expected changed gate: FAIL, exactly one blocking change, `GET /api/v1/availability/BK001`, JSON pointer `/availableCopies`, baseline 4 and candidate 0. The comparison rules set a very high latency threshold to isolate functional regression measurement in this test.

A successful verification prints `STAGE10_EXTERNAL_API=PASS`. The resulting two report directories under `reports/stage10-...` each contain `regression.json`, `regression.md` and replay metadata in `execution.json`. Import the JSON reports into the Stage 9 dashboard. A separate GitHub Actions workflow repeats the two cases and publishes their artifacts.

The unit tests in `CapturePolicyTest` protect existing shop defaults and invalid path configurations. The original shop CI remains in place. Live Docker execution is required before claiming the independent API integration has been verified.
