# ReplayGuard

Automated API regression detection and traffic replay for controlled test environments.

## Stage 1

The repository builds two executable Java 21 archives. The shop is the test subject. ReplayGuard will own capture, replay, comparison and reporting. Each module has a JUnit 5 test that boots its real HTTP server on a loopback port chosen by the operating system and expects a 404 for an unmapped route. The tests use the JDK HTTP client and JUnit directly.

## Build on Windows

Start Docker Desktop in Linux container mode. From the repository root, run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage1.ps1
```

The process-scoped execution policy applies to this invocation. The script uses Maven on PATH when available. Add `-UseDockerMaven` to use Maven 3.9.11 and Temurin 21 from the container image. The first build needs network access to download dependencies. A passing build prints `STAGE1_BUILD=PASS` and records verification in `docs/development-tracker.md`.

## Target architecture

| Component | Responsibility |
| --- | --- |
| shop-api | Product, inventory, cart, quote and order endpoints. Build the baseline from the base revision and the candidate from the proposed change. |
| replayguard | Capture a sanitized request, persist its session and sequence number, send the same replayable input to each version, compare the response pair and render JSON and Markdown. |
| PostgreSQL | Use separate database containers and volumes for baseline, candidate and ReplayGuard. Both shop databases start from the identical versioned fixture. ReplayGuard alone owns recordings. |

The reference case is a tax-exempt item costing INR 1,000, with a 10% coupon. The expected total is INR 900. A change to INR 990 should produce a field-level pricing regression. This case is planned for the shop and regression suite.

## Final repository layout

| Path | Purpose |
| --- | --- |
| pom.xml | Maven parent and module list |
| shop-api/ | Shop application, database migrations, fixtures and tests |
| replayguard/ | Recording, replay, comparison, reporting, storage and tests |
| compose.yaml | Local isolated stack |
| .env.example | Public configuration template |
| .github/workflows/ | CI regression gate and PR summary |
| fixtures/ | Synthetic traffic, mutation cases and clean controls |
| scripts/ | Setup, demonstration and benchmark entry points |
| docs/ | Tracker, architecture, API, demonstration, measurements and interview notes |

Only Stage 1 files are included in this revision. The tracker records the remaining work.
