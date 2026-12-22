# Replay engine

ReplayGuard re-executes one sealed recording session against two fixed origins. Capture permission and replay permission are independent: GET only on shop read routes and POST /cart/price are eligible for replay. All cart mutations and order creation are skipped. Inputs that require credential masking or fail the safety checks are skipped. Dedicated test credentials can be supplied per target.

## API

| Method and route | Purpose |
| --- | --- |
| POST /recordings/sessions/{uuid}/seal | Freeze the session, HTTP 204. Returns 409 if captures remain in flight or any capture was interrupted before persistence. |
| POST /replays | Start a synchronous replay run, HTTP 201 with the run summary |
| GET /replays/{uuid} | Retrieve persisted run summary |
| GET /replays/{uuid}/results?after=0&limit=100 | Retrieve paired outcomes, sorted by capture sequence |

Start body:

```json
{"sessionId":"<sealed session UUID>","parallelism":4}
```

Use parallelism 1 for strict sequential replay; 2–16 for independent safe requests. The engine loads at most one bounded wave at a time, sends each request once to each target, persists results in capture order, and advances to the next wave. Concurrency can reorder execution within a wave. There is one active replay per ReplayGuard process. Capture must finish before sealing. If a process crashes while capturing, its incomplete session cannot be sealed. Begin a new session. If a process dies mid-replay, its persisted RUNNING run is historical incomplete data; start a new run. A finished run records COMPLETE or FAILED, plus measured duration and counts. COMPLETE describes execution of the full session; it may include transport failures and skips. An HTTP 404 or 422 with valid response JSON still counts as a successful exchange. Differences between response pairs are classified in Stage 5.

## Configuration

| Environment variable | Purpose |
| --- | --- |
| RG_BASELINE | Fixed baseline origin (default http://127.0.0.1:8081) |
| RG_CANDIDATE | Fixed candidate origin (default http://127.0.0.1:8082) |
| RG_BASELINE_ID | Baseline revision label |
| RG_CANDIDATE_ID | Candidate revision label |
| RG_BASELINE_BEARER | Optional baseline test bearer |
| RG_CANDIDATE_BEARER | Optional candidate test bearer |
| RG_REPLAY_MAX_REQUESTS | Maximum recordings in a run (default 10000) |

Only process configuration specifies upstream destinations; API callers supply a session identifier and concurrency. Use isolated test targets with the same initial state. The service rejects identical host/port pairs, but the operator or Compose must ensure different DNS names do not point to the same app/database. HTTP redirects are not followed.

## Reproducible verification

Run from the root on Windows:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage4.ps1
```

The script builds the already verified shop JAR once and starts two independent JVMs with separate freshly initialized PostgreSQL containers. ReplayGuard uses a third database. No ports are published. The test first captures read-only requests from the freshly seeded baseline and replays against both copies, sequentially and concurrently. It checks equal starting data, matching clean response pairs and unchanged stock. It then changes the candidate cart to prove that the baseline database is independent and the captured pricing request now returns different totals. Unsafe requests are explicitly skipped. The verification also runs the Stage 3 recording test because sealing changes the capture lifecycle.

Every invocation creates a uniquely named disposable Compose project with fresh databases and applies the same Flyway seed migrations. Cleanup removes that project only. To repeat a clean run after mutating data, rerun the script. For an eventual CI run, replace the two equivalent shop binaries with base and head builds while keeping the seed data equivalent. If recording mutable traffic, use a separate capture environment or recreate both replay databases before executing the replay; this stage's clean test records only read-only traffic before comparing.

The integration test uses an intentionally changed candidate cart to verify raw paired outcomes, not a code mutation benchmark. Stage 5 will compare semantic JSON and report regressions. Stage 6 will automate different revision builds.
