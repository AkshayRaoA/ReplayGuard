# Known limitations and future work

ReplayGuard is designed for authorized synthetic regression environments. Its measured results apply to the evaluated cases and workloads.

| Current limitation | Possible future improvement |
| --- | --- |
| The proxy supports JSON HTTP APIs through fixed upstream origins. The bundled shop policy and configurable exact GET routes are supported; arbitrary API discovery and non-JSON protocols are not. | Reviewed route contracts, additional content types and broader application fixtures. |
| Automatic replay permits approved read-only GETs and the bundled shop's allowlisted side-effect-free pricing POST. | Transaction-isolated write replay with idempotency keys, dependency-aware ordering and database snapshots. |
| Field-name and query redaction cannot identify secrets in arbitrary free text or private identifiers in paths. Synthetic data is required. | Schema-based allowlists, configurable secret scanning, encryption at rest and retention controls. |
| Optional single-operator control-plane key authentication is implemented and tested. It does not provide TLS, multi-user authorization, rate limiting or a production security audit. | TLS termination, scoped identity and authorization, rate limits and independent security review. |
| Runs and sessions persist, but a process crash may leave an incomplete capture or RUNNING replay. | Recovery states, durable execution leases and resumable run management. |
| One engine process permits one active replay; parallelism is bounded to 16 workers. | Distributed work distribution if justified by a larger measured workload. |
| Large unordered arrays and excessive comparison work fail explicitly; report previews and counts are bounded. | Specialized matching and streaming export for larger responses. |
| Timing measurements are affected by JVM startup, networking and contention. | Repeated warmed trials, randomized target order and uncertainty estimates. |
| Functional evaluation uses 23 deliberately planted shop regressions and five clean/ignored controls; a separate timing mutation and timing control were evaluated. A standalone synthetic Python API was also tested. | Independently authored or held-out mutation suites and more diverse API workloads to assess generalization. |
| The repeated load benchmark used 1,000 pairs per trial across eight trials on one laptop. | Larger workloads, longer runs, multiple machines and resource profiling. |
| Hosted GitHub Actions, a deliberately failing pull request and automated same-repository PR summaries have been demonstrated. This does not guarantee enforcement on every repository or fork. | Configure required branch checks where available and validate workflows in additional repositories. |
| The interactive dashboard imports JSON reports and renders findings locally in browser memory. It does not initiate live capture or replay, persist a report catalog or authenticate report provenance. | Authenticated run management and a live report catalog if needed. |
| GitHub Pages deployment succeeded. The public portfolio serves static illustrative examples; it does not host a live JVM, PostgreSQL database or recording API. | Private, authenticated deployment for real test environments if required. |

The test-mode mutation controls are copied only into a disposable candidate build. Never expose that build or the recording API to public traffic. The standard runner uses loopback exposure and random synthetic database credentials. See [evaluation](evaluation.md), [security and benchmark evidence](stage11-results.md), [dashboard](dashboard.md) and [the demonstrated PR](https://github.com/AkshayRaoA/ReplayGuard/pull/1).
