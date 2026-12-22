# Traffic recording

ReplayGuard runs as a reverse proxy for the synthetic shop. Only the configured origin in RG_UPSTREAM is used. The route allowlist accepts shop product, cart, quote and order paths, with strictly validated path components. Redirects are not followed. Client Authorization, Cookie and other arbitrary headers are neither forwarded nor stored. RG_UPSTREAM_BEARER optionally supplies a dedicated test credential from the process environment. ReplayGuard binds to loopback by default. Keep it within an authorized, isolated test environment.

## API

| Method and route | Purpose |
| --- | --- |
| POST /recordings/sessions | Create a session and obtain its UUID |
| GET /recordings/sessions/{uuid}?after=0&limit=100 | List recorded exchanges in sequence order; use the last sequence as the next cursor |
| GET /proxy/products | Forward the shop's catalog endpoint |
| POST /proxy/cart/price | Forward an existing cart and coupon as JSON |
| Other /proxy routes | The allowlisted shop endpoints in docs/shop-api.md |

All /proxy requests must include X-Recording-Session. The proxy returns X-Recording-Id on a stored exchange. Recording sequence numbers are allocated before forwarding; gaps are valid when admission fails. Finish capture requests, then seal the session with POST /recordings/sessions/{uuid}/seal before replay. Sealing is rejected while a capture is in flight or incomplete. Each completed recording includes method, path, redacted query pairs, normalized permitted headers, sanitized request and response JSON, upstream status, duration in milliseconds, failure reason and replay eligibility. Duration measures the upstream exchange, including body transfer. The database stores each exchange atomically after the upstream attempt.

For a successful configuration, create a session, then submit the example shop pricing request via the proxy with its session UUID. With a freshly seeded shop the forwarded quote should return INR 900.

## Configuration

| Environment variable | Default / behavior |
| --- | --- |
| RG_UPSTREAM | http://127.0.0.1:8081 |
| RG_DB_URL | jdbc:postgresql://localhost:5432/replayguard |
| RG_DB_USER | replayguard |
| RG_DB_PASSWORD | supplied locally |
| RG_BIND_ADDRESS | 127.0.0.1 |
| RG_PORT | 8080 |
| RG_CONNECT_TIMEOUT_MS | 2000 |
| RG_REQUEST_TIMEOUT_MS | 5000 |
| RG_MAX_REQUEST_BYTES | 65536 |
| RG_MAX_RESPONSE_BYTES | 1048576 |
| RG_SENSITIVE_FIELDS | comma-separated extra JSON and query field names to mask |
| RG_UPSTREAM_BEARER | optional dedicated synthetic test bearer |

The sanitizer masks known credential fields recursively in JSON objects and arrays. Unknown query values are masked; page, limit and offset retain numeric values. A captured request requiring redaction is ineligible for replay. Only GET and the side-effect-free POST /cart/price can be marked replayable. Order creation and cart edits are recorded but ineligible for replay. Malformed or non-JSON upstream bodies are omitted from storage, with a failure reason. Use synthetic data exclusively. Arbitrary secrets embedded in unrecognized free-text values cannot reliably be detected by field-based redaction.

Requests over the byte limit return 413 before contacting the shop. Invalid JSON returns 400. Unsupported request content types return 415. Upstream timeouts return 504; connection failures and oversized upstream responses return 502. Upstream HTTP statuses are preserved when their body fits the configured limit. Response cookies and redirect locations are not propagated.

## Verification

From the repository root, run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage3.ps1
```

The script runs a disposable PostgreSQL database and builds ReplayGuard in a Java 21 Maven container. The integration test exercises a real HTTP upstream, redaction, concurrency, sequencing, storage surviving a Spring Boot restart, status forwarding, invalid responses, limits and failures. The stub serves deterministic synthetic responses for faults, while the Stage 2 shop tests cover the actual e-commerce endpoints. Stage 4 exercises actual shop instances and stores paired responses for Stage 5 comparison. The verification script removes only its newly created test containers and network.
