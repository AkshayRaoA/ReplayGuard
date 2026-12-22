# ReplayGuard development tracker

| Stage | Implemented | Verified | Pending |
| --- | --- | --- | --- |
| 1. Foundation | Two Maven modules, Java entry points, HTTP startup tests, build script | Windows build and HTTP startup tests passed; commit 4fd68df | Complete |
| 2. Shop | PostgreSQL migrations, seed data, cart, pricing, checkout and tests | Java 21 build, HTTP tests and PostgreSQL integration passed; commit 4e18015 | Complete |
| 3. Recording | Fixed upstream proxy, sessions, PostgreSQL recordings, redaction, limits and integration tests | Java 21 build, forwarding, redaction, timeout and persistence tests passed; commit 9dc8d29 | Complete |
| 4. Replay | Sealed captures, fixed replay targets, bounded waves, persisted outcomes, isolated real-shop tests | Real shop replay, database isolation and safe concurrent execution passed; commit b51aa9c | Complete |
| 5. Comparison | Semantic JSON diffs, path rules, severity gate, latency statistics and JSON/Markdown reports | Semantic comparison, JSON and Markdown reports, and real-shop regression tests passed | Record the Stage 5 Git commit |
| 6. Delivery | — | — | Compose, base/head builds, CI artifacts and permission-scoped PR comments |
| 7. Evaluation | — | — | Test matrix, at least 20 independent mutations, clean controls and benchmarks |
| 8. Handoff | — | — | Demo, measured results, limitations, resume bullets and interview notes |
