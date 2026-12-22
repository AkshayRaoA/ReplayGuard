# ReplayGuard

Automated API regression detection and traffic replay for controlled test environments.

## Local development

ReplayGuard has two Java 21/Spring Boot Maven modules: a deterministic e-commerce API and the traffic capture, replay and reporting engine.

From the repository root, start Docker Desktop with Linux containers, and run the automated regression gate:

```powershell
python .\scripts\run_regression.py --baseline-ref HEAD --output "reports/local-$([Guid]::NewGuid().ToString('N'))"
```

The runner builds the baseline from Git, builds the current candidate source, starts isolated databases and applications, captures the synthetic fixture, replays it and generates JSON and Markdown reports. See [CI and local execution](docs/ci.md) for configuration, exit codes and the GitHub workflow.

Additional API details are available in [shop API](docs/shop-api.md), [recording API](docs/recording-api.md), [replay API](docs/replay-api.md) and [comparison API](docs/comparison-api.md).

## Target architecture

| Component | Responsibility |
| --- | --- |
| shop-api | Product, inventory, cart, quote and order endpoints. Build the baseline from the base revision and the candidate from the proposed change. |
| replayguard | Capture a sanitized request, persist its session and sequence number, send the same replayable input to each version, compare the response pair and render JSON and Markdown. |
| PostgreSQL | Use separate database containers and volumes for baseline, candidate and ReplayGuard. Both shop databases start from the identical versioned fixture. ReplayGuard alone owns recordings. |

The reference case is a tax-exempt item costing INR 1,000, with a 10% coupon. The expected total is INR 900. The Stage 6 local smoke test independently compiles a temporary code mutation that applies 1% instead of 10%, and requires the regression gate to report INR 990.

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

The [development tracker](docs/development-tracker.md) records implementation and verification status. The evaluation suite and final measurements follow in Stage 7.
