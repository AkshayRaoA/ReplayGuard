# ReplayGuard

**Catch API regressions before code ships.**

A ₹1,000 order with a 10% coupon should cost ₹900. A pricing change silently returns ₹990 instead. Both versions respond with HTTP 200, but ReplayGuard detects the change at `POST /cart/price` → `/total` and fails the configured CI gate.

[Try the interactive demo](https://akshayraoa.github.io/ReplayGuard/) · [See the actual failing pull request](https://github.com/AkshayRaoA/ReplayGuard/pull/1)

![ReplayGuard portfolio showing the illustrative ₹900 to ₹990 coupon pricing regression](docs/images/regression-example.png)

*Illustrative regression preview. The linked pull request demonstrates the actual CI failure and automated report.*

## Results

- **Caught 23 of 23 planted functional regressions**, with zero false positives across five clean or deliberately ignored functional controls. A separate latency regression was also detected.
- **8,000 successful replay pairs** across eight synthetic load trials, with zero failed or skipped pairs.
- **302.94 replay pairs/s** median throughput at 16 workers, 2.34× the one-worker median, on a local synthetic Python API workload.

These are controlled measurements on one laptop, not estimates of production capacity or detection accuracy on unseen bugs. See the [functional evaluation and shop benchmark](docs/evaluation-results.md), [evaluation methodology](docs/evaluation.md) and [extended replay benchmark](docs/stage11-results.md) for full tables, controls and test conditions.

## How it works

1. **Record:** capture authorized synthetic HTTP requests through a fixed-upstream proxy, redact sensitive fields and persist recordings in PostgreSQL.
2. **Replay:** execute eligible requests against baseline and candidate builds, using isolated environments and bounded concurrency.
3. **Compare:** detect status, semantic JSON and latency differences using configurable rules.
4. **Gate:** publish JSON and Markdown reports, fail GitHub Actions at the configured severity threshold and post a same-repository pull request summary.

**Stack:** Java 21 · Spring Boot · PostgreSQL · Docker Compose · Python · GitHub Actions

[Architecture and sequence diagrams](docs/architecture.md) · [CI configuration](docs/ci.md)

## Quick start

Requires Git, Python 3.10+, and Docker with Linux containers and Docker Compose. Java 21 and Maven run inside Docker.

From a cloned repository in PowerShell:

```powershell
python .\scripts\run_regression.py --baseline-ref HEAD --output "reports/local-$([Guid]::NewGuid().ToString('N'))"
```

The runner creates isolated synthetic environments, captures fixtures, replays requests, writes reports and removes its disposable containers and volumes. Exit codes: 0 = gate passed, 1 = gate failed, 2 = execution or configuration error.

To reproduce the clean and intentionally broken pricing controls:

```powershell
python .\scripts\verify_stage6.py
```

Open `dashboard/index.html` and import a generated `regression.json` to inspect a report locally. No server is required.

## Documentation

- [Architecture](docs/architecture.md) and [CI workflow](docs/ci.md)
- [Recording API](docs/recording-api.md), [Replay API](docs/replay-api.md), [Comparison API](docs/comparison-api.md) and [Shop API](docs/shop-api.md)
- [Evaluation methodology](docs/evaluation.md), [functional and shop results](docs/evaluation-results.md) and [extended benchmark](docs/stage11-results.md)
- [Independent Python API integration](docs/external-api.md) and [security checks](docs/hardening.md)
- [Dashboard](docs/dashboard.md), [portfolio deployment](docs/portfolio.md) and [reproducible demonstration](docs/demo.md)
- [Known limitations](docs/limitations.md)

Use only authorized test environments and synthetic data. The static public demo is a report viewer, not a hosted recording or replay service.
