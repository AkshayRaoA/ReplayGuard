# ReplayGuard development tracker

| Stage | Implemented | Verified | Pending |
| --- | --- | --- | --- |
| 1. Foundation | Two Maven modules, Java entry points, HTTP startup tests, build script | Windows build and HTTP startup tests passed; commit 4fd68df | Complete |
| 2. Shop | PostgreSQL migrations, seed data, cart, pricing, checkout and tests | Java 21 build, HTTP tests and PostgreSQL integration passed | Record the Stage 2 Git commit |
| 3. Recording | — | — | Fixed upstream, redaction, limits, sessions and persistent traffic |
| 4. Replay | — | — | Safe routes, ordering, bounded concurrency and isolated database reset |
| 5. Comparison | — | — | Semantic JSON diffs, severity, latency rules and reports |
| 6. Delivery | — | — | Compose, base/head builds, CI artifacts and permission-scoped PR comments |
| 7. Evaluation | — | — | Test matrix, at least 20 independent mutations, clean controls and benchmarks |
| 8. Handoff | — | — | Demo, measured results, limitations, resume bullets and interview notes |
