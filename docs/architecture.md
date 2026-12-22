# System architecture

ReplayGuard is a Maven multi-module Java 21/Spring Boot application, using a demonstration shop as the test subject. There are two deployable applications, three isolated database instances during regression evaluation, and a CI script orchestrating the lifecycle.

```mermaid
flowchart TD
    Client["Synthetic test client"] -->|HTTP| Capture["RecordingController"]
    Capture -->|Fixed allowlisted origin| Baseline["Baseline shop-api"]
    Baseline --> BaselineDB[("Baseline PostgreSQL")]
    Capture -->|Sanitized exchanges| Recording[("ReplayGuard PostgreSQL")]
    Recording --> Replay["ReplayService"]
    Replay --> Baseline
    Replay --> Candidate["Candidate shop-api"]
    Candidate --> CandidateDB[("Candidate PostgreSQL")]
    Replay -->|Paired outcomes| Recording
    Recording --> Compare["ReportService / SemanticComparator"]
    Compare --> Report["JSON and Markdown"]
```

## Capture and replay sequence

```mermaid
sequenceDiagram
    participant Client as Test client
    participant RG as ReplayGuard
    participant Base as Baseline
    participant Cand as Candidate
    participant DB as ReplayGuard DB
    Client->>RG: Create session
    RG->>DB: Store session
    Client->>RG: Capture request with session UUID
    RG->>DB: Reserve sequence and mark in-flight
    RG->>Base: Forward allowed request
    Base-->>RG: HTTP status, response
    RG->>DB: Persist sanitized exchange
    RG-->>Client: Original response and recording UUID
    Client->>RG: Seal session
    RG->>DB: Seal after in-flight captures finish
    Client->>RG: Start replay
    loop Bounded wave of eligible inputs
        RG->>Base: Replay test request
        Base-->>RG: Baseline outcome
        RG->>Cand: Replay same test request
        Cand-->>RG: Candidate outcome
        RG->>DB: Persist paired outcomes in sequence order
    end
    Client->>RG: Request report
    RG->>DB: Read paired outcomes
    RG-->>Client: JSON or Markdown gate report
```

## Components and responsibilities

| Component | Responsibility |
| --- | --- |
| CapturePolicy | Strict method/path allowlist; separately decides whether replay is eligible |
| RecordingController | Request admission, byte limits, capture session lifecycle, forwarding and response handling |
| TrafficSanitizer | Recursive JSON field masking, query parameter masking, constrained headers |
| UpstreamClient | Fixed origin, no redirects, timed HTTP requests and bounded response consumption |
| RecordingStore | Transactional sequence reservation, completion, sealing and paginated reads |
| ReplayService | Sealed-session validation, bounded Java thread pool, fixed baseline and candidate targets |
| ReplayStore | Durable replay run metadata, paired outcomes, status counts and pagination |
| SemanticComparator | Recursive JSON differences, exact numeric comparisons, path rules and latency decisions |
| ReportService | Scenario summaries, pass/fail gate, endpoint statistics, JSON report |
| MarkdownReport | Escaped human-readable report |
| ShopService and Pricing | Inventory/cart persistence, transactional checkout, deterministic BigDecimal pricing |

Flyway versioned migrations create the shop and recording schemas. The main tables are product, coupon, cart, cart_item and shop_order in each shop; recording_session, traffic_recording, replay_run and replay_result in ReplayGuard. Capture and replay refer to stable UUIDs and sequence numbers independently.

## Database isolation and concurrency

The Compose runtime uses a separate PostgreSQL instance for each shop with the identical versioned synthetic seed. The automation creates fresh disposable database instances for every gate. Capture uses the baseline fixture through the proxy and the fixture contains only read-only and side-effect-free pricing requests. Replay validates eligibility and seals the recording before execution. Parallelism 1 preserves execution order; 2–16 workers allow concurrent independent requests in bounded waves, with outcomes stored in capture order.

Checkout uses a cart row lock, stock updates with conditional inventory checks in deterministic SKU order, and a unique constraint on the cart-to-order relationship. A failed checkout rolls back all changes, while an equivalent retry returns the existing order. State-changing endpoints are excluded from automatic replay.

## CI

```mermaid
flowchart TD
    PR["Pull request"] --> Tests["Java unit and PostgreSQL integration tests"]
    PR --> Build["Build base and head JARs"]
    Build --> Compose["Fresh isolated Compose environment"]
    Compose --> Capture["Capture and replay fixtures"]
    Capture --> Compare["Compute regression report"]
    Compare --> Gate{"Gate passes?"}
    Gate -->|Yes| Pass["Successful check"]
    Gate -->|No| Fail["Failed check"]
    Pass --> Artifact["Report artifacts"]
    Fail --> Artifact
    Artifact --> Comment["Same-repository PR summary when permitted"]
```

Read-only token permissions are used in build jobs. The separate same-repository comment job receives bounded summary data and does not execute checked-out candidate code.
