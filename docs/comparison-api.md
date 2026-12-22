# Semantic comparison and regression reports

ReplayGuard compares stored baseline and candidate responses for a completed replay. JSON object property order and insignificant numeric formatting do not change the result. Numerical calculations use BigDecimal. The report identifies the exact RFC 6901 JSON pointer for each difference, including escaped object keys. Empty pointer means the whole response. HTTP status uses @status, latency uses @durationMs, and replay failures use @replay.

## API

| Method and route | Response |
| --- | --- |
| POST /replays/{uuid}/report | Structured JSON report |
| POST /replays/{uuid}/report/markdown | Human-readable Markdown report |

An empty body uses the strict functional comparison defaults. An example rules body:

```json
{
  "ignorePaths": ["/timestamp", "/requestId", "/items/*/updatedAt"],
  "unorderedArrayPaths": ["/tags"],
  "numericTolerances": {"/tax": 0.01},
  "latencyMinIncreaseMs": 100,
  "latencyRatio": 2,
  "failAt": "HIGH",
  "maxBlockingRequests": 0
}
```

Rules apply to all responses in a report. Paths are JSON pointers with an optional wildcard segment * matching one object key or array index. Empty pointer addresses the whole JSON document. Use ~0 for a literal tilde and ~1 for a slash in a key. Use wildcard index rules inside unordered arrays; index rules refer to baseline positions. Numeric tolerance is an absolute inclusive difference: 900 and 900.00 compare equal, and a tolerance of 0.01 accepts a difference of exactly 0.01. Exact tolerance paths take precedence over wildcard matches; then fewer wildcard segments win, followed by lexical order to break ties. Explicitly named ignores also cover the ignored subtree. No timestamp or random-ID field is ignored by default.

Unordered arrays use multiset semantics with maximum matching, so duplicate counts and overlapping numeric tolerances work correctly. Ordered arrays compare by index. Missing JSON values carry present=false; explicit JSON null carries present=true and json="null". Values in reports use JSON-encoded strings for exact type and precision. Large old/new values are previewed at 2048 characters with truncated=true; the full sanitized responses remain in /replays/{uuid}/results.

## Severity and gate

| Category | Severity |
| --- | --- |
| Changed HTTP status | HIGH |
| Missing response body, field or array item | HIGH |
| New body | HIGH |
| Newly added field or ordered array item | MEDIUM |
| Changed type or value | HIGH |
| Changed unordered array | HIGH |
| Significant latency increase | MEDIUM |
| Failed transport, invalid stored JSON or comparison work limit | HIGH |

A latency regression requires **both** the configured absolute increase and the configured ratio, inclusive (defaults 100 ms and 2x). Timing data is measured from persisted replay outcomes; median and nearest-rank p95 use pairs with two valid exchanges, including non-2xx HTTP responses. Per-request elapsed time includes the upstream response body transfer. Local startup and resource contention can affect timing, so use repeated workloads for performance claims.

A run passes when it completed, has at least one successful pair, has no replay or comparison failures, and the number of requests at or above failAt does not exceed maxBlockingRequests (default zero). HIGH is the default gate threshold; select MEDIUM to gate on added fields and significant timing differences too. Skipped unsafe requests are reported but do not count as regressions. An all-skipped run fails.

The JSON report includes the full replay summary, rules, gate decision, affected/blocking request counts, comparison failures, per-endpoint timing/counts and findings. The Markdown report renders the same information as tables. The report evaluates all stored pairs up to the summary's result count. For a large report, the display is limited to 1000 affected/skipped requests, 5000 differences overall and 100 differences per request. Counts and gate severity still consider every evaluated difference. Limits are indicated in the report. Unordered matching beyond 128 elements, excessive comparison work or extreme numeric precision/scale produce explicit comparison failures instead of silently passing. Full sanitized response pairs are accessible through the existing paginated results endpoint. Reports are generated from stored results and do not replay traffic.

## Verification

From the repository root on Windows:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage5.ps1
```

The script uses the Stage 4 disposable stack. Unit tests cover status changes, nested differences, escaped pointers, null versus missing, type changes, exact decimals, tolerances, ignore rules, ordered and unordered arrays, duplicate matching, timing and invalid responses. The real-shop test verifies a clean gate, a failed gate after intentionally changing the candidate cart, exact pricing differences in the report, Markdown output, configurable blocking threshold and a failing all-skipped run. The recording suite is repeated because capture and replay now use decimal-preserving JSON trees.

The real-shop fixture changes candidate cart state only to validate the comparison/report pipeline. Independent application code mutations and measured detection metrics are planned for Stage 7.
