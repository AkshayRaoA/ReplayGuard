# Reproducible regression gate

ReplayGuard builds an executable baseline shop from a Git revision and an independent candidate shop from the proposed source. Each receives a separately seeded PostgreSQL database. ReplayGuard stores captures and replay results in a third PostgreSQL database. The runtime uses Docker Compose on a private project network, with only an ephemeral loopback port published for the engine.

## Run the automated gate locally

Start Docker Desktop (Linux containers). Requirements are Python 3.10+, Git and Docker Compose. From the repository root in PowerShell:

```powershell
python .\scripts\run_regression.py --baseline-ref HEAD --output "reports/local-$([Guid]::NewGuid().ToString('N'))"
```

Use any available baseline commit or branch in place of HEAD. The candidate is the current working tree. The baseline comes from a temporary git archive, so the command does not switch branches or alter tracked source files. An alternate candidate source can be used with --candidate-source and --candidate-id. The runner requires the same versioned shop seed file in both revisions. The fixture uses known read-only routes and the side-effect-free pricing POST; version changes that intentionally alter seed data or fixture expectations require updating the controlled test setup coherently.

The runner builds the JARs in the cached Java 21/Maven image, starts a new Compose project, captures fixtures/traffic.json from the baseline, seals the session, replays it against both versions, fetches JSON and Markdown reports under the specified output folder and cleans up its own containers and database volume. Shop databases are temporary, and both receive their migrations at startup. The engine database volume persists for the lifetime of the Compose project. The CLI generates random local database passwords for each run. No password is saved to a report or supplied to GitHub.

| Exit code | Meaning |
| --- | --- |
| 0 | Regression gate passed, all fixture requests replayed and cleanup succeeded |
| 1 | Completed regression gate failed |
| 2 | Build, environment, capture, reporting or cleanup error |

Output contains regression.json, regression.md and execution.json if execution reaches reporting. The JSON report includes semantic differences, severity, latency and gate decisions. execution.json includes actual wall time, capture duration, replay duration and verified fixture counts. A partial or failed run cannot pass the CLI gate even if the report permits skips.

Pass --fixture, --rules or --parallelism to choose a different synthetic workload, comparison configuration or concurrency. The default rules gate on HIGH severity and record MEDIUM latency and schema warnings. To make MEDIUM findings block CI, set failAt to MEDIUM in fixtures/comparison-rules.json.

## Verify the local delivery stage

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage6.ps1
```

This builds independent copies of the current shop and runs the clean fixture. It then creates a controlled 10% to 1% discount mutation exclusively in temporary archived source and recompiles the mutant shop. The negative control must produce a HIGH /total change from 900 to 990 and a failed gate, using new isolated databases. The script leaves only the two report directories and normal ignored build artifacts. The tracked source is unaffected by the temporary mutation.

## GitHub Actions

The workflow in .github/workflows/replayguard.yml runs on PRs targeting main, pushes to main, and manual dispatch. The Java test job runs PostgreSQL shop tests and recording/replay/comparison integration suites. The API regression gate job builds the exact PR base and head commit separately, uses the same local runner and emits JSON/Markdown artifacts on successful and failing gates. Push and manual runs compare the current commit to itself as a clean control. The first push of the completed project creates this clean main baseline; subsequent PRs use actual base and candidate versions. Once the workflow has run, require both the Java unit and integration tests check and API regression gate check on main.

The build and test jobs have read-only repository permissions, check out with credentials disabled, and require no external secrets. Fork PRs run on pull_request, subject to GitHub's normal fork approval policy. A separate write-enabled comment job runs only for same-repository PRs. It never checks out or executes candidate files and accepts only bounded integer fields from the uploaded summary. It creates or updates one bot comment. If repository settings deny comment writes, artifacts and gate status remain usable. The hosted workflow can be verified after publishing to GitHub.

## Manual Compose operation

For manual use, build the three JARs, supply their absolute paths and passwords via process environment variables (the variables are listed in .env.example), and start compose.yaml with a unique project name. Use docker compose port engine 8080 to find the local URL. Keep the project running to inspect persisted sessions with the recording and replay APIs. Recreate both shop database containers before any comparison that requires the seeded starting state. The automated runner does this every time. Remove only your disposable project once you no longer need its test data.
