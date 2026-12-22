# Controlled regression evaluation and benchmarks

Run from the repository root on Windows, with Docker Desktop running:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage7.ps1
```

The evaluator builds the baseline shop and engine from the committed revision in a temporary Git archive. It then generates a candidate by applying explicitly checked source modifications and copying two Java evaluation support classes into the temporary shop source. It builds one candidate JAR containing 24 independently selectable controlled mutation modes (23 functional and one latency), plus five clean/harmless functional controls. The evaluator selects exactly one mode before each synchronous replay. The selection endpoint exists exclusively in this disposable candidate build; normal shop and CI builds contain no mutation selector. The Compose evaluation override binds shop and engine ports only to loopback. Temporary source, candidate JAR and synthetic databases are cleaned up on completion.

## Controlled workload

Both shops start from the same Flyway fixtures. In clean mode, the test creates cart 1000 in both shops and adds two lamps and three pens to exercise quantity and nonzero tax. It captures the existing 14-request fixture plus three taxable-cart requests, then closes and seals the recording. Subsequent mutations operate on the same read-only fixture, without cart/order writes. Only one variant is active at a time. Reusing warmed containers limits repeated builds and isolates code-induced differences from database changes.

The cases and expected endpoint, difference category and escaped JSON pointer are listed in scripts/evaluation_mutations.py. They cover discount rates, quantity calculations, tax, rounding, totals, currency, inventory, pricing, catalog filtering, cart contents, coupon validation, HTTP statuses, field absence, type changes, added fields, nested data and latency. The harmless controls cover a clean copy, reordered object properties, numeric formatting, a random request ID explicitly excluded by a rule, and unordered catalog items under the explicitly configured root-array rule. Ordering is treated as insignificant only for this evaluation configuration.

## Evaluation metrics

For the functional matrix, timing classification uses a 60-second minimum increase to suppress incidental runtime variation. The severity threshold is MEDIUM to include newly added fields. Expected outcomes are assigned from the known independent mutation, before comparing reports. A semantic prediction is a failed gate. Status-only prediction is any HTTP status change. The naive baseline compares status or exact stored sanitized JSON string (capture normalization may already normalize whitespace or decimal formatting). These three methods examine the identical persisted response pairs.

The confusion matrix counts **scenarios**, not individual JSON differences. Report TP, TN, FP, FN, recall, precision and false-positive rate with denominators implied by the case counts. Additionally verify the exact expected category, endpoint and pointer so an unrelated difference cannot satisfy a case. The separate timing matrix uses one clean case and a deliberate 700 ms delay with 250 ms minimum increase and 1.5x ratio. It records clean timing false positives if they occur.

The program saves the real observed reports to benchmark-results/stage7-.../cases, metrics.json and summary.md. It also writes docs/evaluation-results.md for GitHub. A transport or comparison failure makes the evaluation incomplete, and missing expected differences or clean functional false positives fail the quality check after saving evidence. No metrics are hardcoded.

## Performance

The default run captures and replays 100 requests at concurrency 1, 4 and 8; then 1000 requests at concurrency 4 and 8. Each request is a known safe successful fixture request, and each pair entails two upstream HTTP calls. Before measuring, both versions are warmed by direct requests. Capture runs with an 8-worker bounded pool. Replay duration comes from the persisted replay summary, excluding report generation. Capture duration is measured with a monotonic wall clock. Median and nearest-rank p95 response latencies come from actual pairs. The overhead test alternates direct/recorded request order for 60 matched samples and reports the distribution of paired latency differences, including local HTTP and DB overhead. Docker memory is sampled after the workload if available; it is a snapshot, not peak memory.

To scale the large workload to 10000 requests, run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage7.ps1 -BenchmarkRequests 10000
```

This is an optional longer measurement on the same hardware. The default 1000-request run establishes a reproducible measured result first. All results apply to the recorded hardware and concurrency settings and should not be presented as production capacity.
