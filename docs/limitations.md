# Known limitations and future work

ReplayGuard is a portfolio-grade tool for authorized synthetic regression environments. Its measured results apply to the explicitly evaluated cases and workload.

| Current limitation | Possible future improvement |
| --- | --- |
| The proxy is restricted to shop routes and supports JSON responses. | Configurable reviewed route contracts, additional content types and generic application fixtures. |
| Automatic replay permits read-only GETs and the allowlisted side-effect-free pricing POST. | Transaction-isolated write replay with idempotency keys, dependency-aware ordering and database snapshots. |
| Field-name and query-based redaction cannot identify secrets in arbitrary unknown free-text values. | Schema-based allowlists, configurable secret scanning, encryption at rest, retention and authenticated multi-user access. Synthetic data is required. |
| Runs and sessions persist, but a process crash may leave an incomplete capture or RUNNING replay. | Recovery states, durable execution leases and automatic resumable run management. |
| One engine process permits one active replay; parallelism is bounded to 16. | Distributed work distribution if justified by a measured larger workload. |
| Large unordered arrays and excessive comparison work fail explicitly; report detail previews and counts are bounded. | More specialized exact/multiset matching and streaming report export for large responses. |
| Timing measurements can be affected by startup, local networking and contention. | Repeated independent warmed trials, randomized target order and confidence intervals. |
| Evaluation uses 24 controlled mutations and six clean controls (five functional, one timing) from one synthetic domain. | More workloads, independent applications and additional externally sourced mutation scenarios. |
| Benchmarks reach 1,000 requests on the measured laptop. | Repeat with 10,000 using the parameterized benchmark when resources and time permit. |
| GitHub workflow definitions and local gates are implemented; hosted Actions and PR commenting remain unverified until the repository is published. | Verify the hosted jobs, test a deliberately failing PR, and configure required checks. |
| No UI dashboard is included. | A separate optional view driven by existing report APIs. |

The test-mode mutation controls are copied only into a disposable candidate build during evaluation. Never expose that build or recording API to public traffic. The standard runner uses local loopback exposure and random synthetic database credentials.
