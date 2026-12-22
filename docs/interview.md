# Resume and technical interview notes

## Resume bullets

- Built a Java 21/Spring Boot API regression engine that records sanitized HTTP traffic in PostgreSQL and replays it against isolated baseline/candidate builds, detecting all 23 controlled functional regressions with 100% scenario-level recall and precision and zero false positives across five clean controls.
- Implemented bounded concurrent Java replay with deterministic database isolation, processing 1,000 request pairs in 6.09 seconds at eight workers (164.31 pairs/s, 328.62 upstream requests/s); achieved 3.04x throughput on the same 100-request workload versus one worker.
- Automated a Docker Compose and GitHub Actions regression gate with exact semantic JSON diffs, configurable tolerances, and JSON/Markdown artifacts; demonstrated a real pricing-code mutation changing a ₹900 quote to ₹990 and correctly failing the gate.

The numbers come from the local measured evaluation and smoke test. These are controlled synthetic scenario metrics, not general production accuracy claims. Hosted CI execution remains pending publication.

## Project pitch (approximately 45 seconds)

ReplayGuard is a developer tool for finding API behavior changes before code is merged. It captures a sanitized request and response in an authorized synthetic environment, stores them in PostgreSQL, and replays the same safe inputs against baseline and candidate versions running on separate seeded databases. The engine compares the resulting HTTP status, semantic JSON and response duration, produces exact field differences and decides whether a CI gate should fail. The demonstration is a discount bug where a ₹900 quote becomes ₹990 even though both versions return HTTP 200. In my controlled evaluation it detected all 23 functional mutations and one latency mutation, with zero false positives in the five functional clean controls and the separate timing control.

## Interview questions

**1. How does it differ from a conventional API test suite?**

It reuses recorded realistic request inputs and compares behavior across application revisions. Tests still validate expected behavior directly; replay detects unexpected differences on captured inputs even when no assertion was initially written for that field.

**2. Why use a reverse proxy?**

It observes the original method, path, permitted metadata, body, HTTP response and duration at a central boundary. It also allows destination validation, request limits and sanitization before persistence. The proxy uses fixed origins and reviewed routes.

**3. What does a recording session contain?**

It includes a session UUID, unique recording IDs and ordered sequence numbers for sanitized exchanges. Captures reserve sequence numbers before forwarding and complete persistence transactionally. Sealing prevents new captures and rejects in-flight or incomplete sessions.

**4. Why not replay all POST requests?**

A write could produce duplicate orders or contaminate data. The engine accepts only read-only routes and the explicitly side-effect-free pricing POST. Writes are captured only in synthetic testing and are ineligible for automatic replay.

**5. How do you ensure equivalent starting states?**

The baseline and candidate have separate PostgreSQL instances with identical versioned seed fixtures. Each automated gate starts fresh databases; capture uses safe fixture requests. The evaluation additionally prepares an equivalent taxable cart in each shop to test quantities and taxes.

**6. How is the replay concurrent?**

A bounded thread pool handles independent requests in waves. Each operation sends the input to both targets, collects its outcomes, and stores the pair in original sequence order. Parallelism 1 preserves execution order; higher levels permit execution overlap. The engine prevents overlapping active runs in one process.

**7. How does semantic JSON comparison work?**

It recursively walks JSON objects and arrays. It ignores object key ordering, checks explicit null against absent fields, compares numeric values as BigDecimal, resolves path-based tolerances and exclusions, and reports RFC 6901 JSON pointers. Configured unordered arrays use multiset matching so duplicates are handled correctly.

**8. Why use BigDecimal?**

Binary floating-point arithmetic can create rounding artifacts in monetary calculations and numerical comparison. The shop rounds discounts and taxes deterministically to two decimals, while the comparator uses exact decimal arithmetic and explicitly configured absolute tolerance.

**9. How do you classify regressions?**

Status changes, changed values/types and removed fields are HIGH by default. Added fields and significant latency changes are MEDIUM. The report threshold and allowed number of blocking requests are configurable; execution failures or all-skipped runs fail regardless.

**10. How do you avoid false positives?**

The comparator ignores non-semantic formatting changes and supports configured paths, numeric tolerance and unordered arrays. Timing uses minimum absolute increase and ratio conditions; the functional evaluation disables noise from latency and tests a deliberate delay separately. The naive stored JSON string comparison produced four false positives among five harmless functional controls.

**11. How do you protect captured credentials?**

Credential-bearing headers are excluded, known sensitive JSON fields are masked recursively, known numeric query values are permitted and other query values are masked. Requests with redacted input are excluded from replay. Configured test bearer credentials come from environment variables. Field-based masking cannot identify all possible free-text secrets, so the project uses synthetic data only.

**12. How does the shop prevent duplicate checkout?**

It locks the cart row, checks for an existing order, reserves inventory through conditional updates, and saves the order in one transaction. A unique cart-order constraint backs up idempotency. If inventory is insufficient, the transaction rolls back.

**13. How do you evaluate accuracy?**

The ground truth is a set of independently selected controlled code/contract mutations and harmless controls. The case—not each changed JSON field—is the classification unit. The functional matrix contained 23 positives and five negatives. The semantic comparator had TP=23, TN=5, FP=0, FN=0. Status-only detected four regressions, and naive string equality detected all 23 but flagged four clean controls.

**14. What does the benchmark measure?**

It reports replay pairs per second, with two upstream requests per pair; capture throughput; response median and p95; matched direct/proxy overhead; and a container memory snapshot. On the measured local environment, 1,000 pairs took 6.086 seconds with eight workers. One worker versus eight on 100 requests improved throughput from 42.09 to 128.04 pairs/s. The results are from a warmed local synthetic workload.

**15. How is CI integrated securely?**

The pull request workflow builds the base and head Git revisions in read-only token jobs, runs tests, creates isolated environments, executes the regression gate and uploads artifacts. A separate write-enabled job consumes only bounded summary values for same-repository PR comments, without executing checked-out candidate code. Fork handling follows GitHub's restricted token permissions.

**16. What would you improve next?**

I would evaluate more independent APIs, add authenticated multi-user capture with stronger data policies, durable session/run recovery, transaction-aware write replay, additional statistical performance sampling, and large-response streaming reports as measured workload demands.
