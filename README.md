# ReplayGuard

**Automated API regression detection and traffic replay engine**

ReplayGuard helps developers find unintended API behavior changes before merging a pull request. It captures authorized synthetic API traffic, replays identical eligible requests against baseline and candidate builds with isolated PostgreSQL databases, and reports exact response differences and a configurable CI gate.

For example, a pricing change turns a ₹1,000 order with a 10% coupon from ₹900 into ₹990. Both responses may still return HTTP 200. ReplayGuard identifies the affected JSON path and fails the regression gate.

| Endpoint | Difference | Baseline | Candidate | Severity |
| --- | --- | ---: | ---: | --- |
| POST /cart/price | /total | 900 | 990 | HIGH |
| POST /cart/price | /discount | 100 | 10 | HIGH |

The local Stage 6 verification compiled this pricing mutation in a temporary source tree and confirmed that the gate failed, while equivalent builds passed.

## Measured results

The controlled evaluation used 23 functional code/contract mutations, five equivalent or deliberately ignored functional controls, and a separate delayed-response case with a clean timing control.

| Functional comparator | Detected regressions | Recall | Precision | False-positive rate |
| --- | ---: | ---: | ---: | ---: |
| ReplayGuard semantic | 23/23 | 100% | 100% | 0/5 (0%) |
| HTTP status only | 4/23 | 17.4% | 100% | 0/5 (0%) |
| Stored JSON string equality | 23/23 | 100% | 85.2% | 4/5 (80%) |

ReplayGuard also detected the independent 700 ms latency mutation and produced no false positive in the clean timing control.

| Local replay workload | Workers | Replay time | Replay pairs/s |
| ---: | ---: | ---: | ---: |
| 100 requests | 1 | 2.376 s | 42.09 |
| 100 requests | 4 | 1.029 s | 97.18 |
| 100 requests | 8 | 0.781 s | 128.04 |
| 1,000 requests | 4 | 8.984 s | 111.31 |
| 1,000 requests | 8 | 6.086 s | 164.31 |

Each pair includes one baseline and one candidate request, so the final measured workload corresponds to 328.62 upstream requests/s. Capture throughput reached 125.85 requests/s at eight capture workers. The median paired proxy overhead was 19.556 ms over 60 matched local samples.

These are measured scenario-level results on one Windows laptop with 16 logical CPUs and Docker allocated approximately 7.6 GiB of memory. They are not estimates of production capacity or universal detection accuracy. See [full evaluation results](docs/evaluation-results.md) for case labels, timing distributions, environment and memory snapshot, and [methodology](docs/evaluation.md) for the reproducible workload.

## Architecture

```mermaid
flowchart TD
    F["Synthetic test requests"] --> P["Recording proxy"]
    P --> B["Baseline shop"]
    B --> BD[("Baseline PostgreSQL")]
    P --> R[("ReplayGuard PostgreSQL")]
    R --> E["Replay engine"]
    E --> B
    E --> C["Candidate shop"]
    C --> CD[("Candidate PostgreSQL")]
    E --> S["Semantic comparison"]
    S --> O["JSON and Markdown reports"]
    O --> G["GitHub Actions regression gate"]
```

- **shop-api:** Spring Boot REST application with products, inventory, carts, coupons, prices, taxes and transactional orders.
- **replayguard:** Fixed-upstream HTTP proxy, recording sessions, credential redaction, request allowlist, bounded replay concurrency, semantic JSON comparison and reporting.
- **PostgreSQL:** Independent databases for both shop versions and a separate recording and replay database.
- **GitHub Actions:** Read-only test/build jobs, base/head regression gate, report artifacts and permission-scoped same-repository pull request comments.

See [architecture and sequence diagrams](docs/architecture.md).

## Quick start

Requirements: Git, Python 3.10+, Docker Desktop with Linux containers and Docker Compose. Maven and Java 21 run inside Docker. The first build downloads public images and Maven dependencies.

From the cloned repository root in PowerShell:

```powershell
python .\scripts\run_regression.py --baseline-ref HEAD --output "reports/local-$([Guid]::NewGuid().ToString('N'))"
```

This creates a fresh synthetic environment with separate shop databases, captures the fixture, replays the requests, generates reports and removes its own disposable containers and volumes.

To reproduce the clean and deliberately mutated pricing controls:

```powershell
python .\scripts\verify_stage6.py
```

To reproduce the full controlled evaluation and the 1,000-request benchmark:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage7.ps1
```

Output is saved under the ignored report/benchmark directories; the evaluation script also records measured results in `docs/evaluation-results.md`.

## Regression gate

The runner exits with 0 for a passing complete gate, 1 for a completed failing gate, and 2 for an execution/configuration error. It compares statuses, JSON values and types, absent versus null fields, nested arrays, tolerances and timing. Rules can ignore specific JSON pointers or select unordered arrays. Unsafe, redacted or state-changing requests are ineligible for replay.

On a pull request targeting main, the workflow checks out and builds the exact base and head revisions. Reports are uploaded as artifacts and the regression job fails at the configured threshold. The hosted workflow is ready for verification after the repository is published.

## Repository guide

| Folder or file | Purpose |
| --- | --- |
| [shop-api](shop-api/) | Domain, persistence, REST API and checkout tests |
| [replayguard](replayguard/) | Recording, replay, comparison, reports and tests |
| [fixtures](fixtures/) | Synthetic traffic, comparison rules, evaluation-only mutation support |
| [scripts](scripts/) | Runner, verification, evaluation and build automation |
| [compose.yaml](compose.yaml) | Isolated local runtime |
| [.github/workflows](.github/workflows/) | CI regression workflow |
| [docs](docs/) | Architecture, API, metrics, demo and development notes |

## Documentation

- [Shop API](docs/shop-api.md) · [Recording API](docs/recording-api.md) · [Replay API](docs/replay-api.md) · [Comparison API](docs/comparison-api.md)
- [Local execution and CI](docs/ci.md) · [Demonstration and GitHub publication](docs/demo.md)
- [Evaluation methodology](docs/evaluation.md) · [Measured results](docs/evaluation-results.md)
- [Known limitations and future improvements](docs/limitations.md) · [Interview notes and resume bullets](docs/interview.md)
- [Development tracker](docs/development-tracker.md)
