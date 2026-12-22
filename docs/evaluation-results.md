# ReplayGuard measured evaluation

Baseline revision: `250b10d0929bddb8201ce099f2d8cd79b99de3d0`

## Environment

- Windows-10-10.0.26300-SP0
- Processor: Intel64 Family 6 Model 186 Stepping 2, GenuineIntel; host logical CPUs: 16
- Docker: CPUs=16 memoryBytes=8164069376 OS=Docker Desktop version=29.9.2
- Two independently seeded shop databases, one engine database; warmed HTTP services.
- One independently selected mutation per case in a disposable candidate-only test build.

## Functional detection (scenario level)

| Comparator | TP | TN | FP | FN | Recall | Precision | False-positive rate |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| ReplayGuard semantic | 23 | 5 | 0 | 0 | 100.0% | 100.0% | 0.0% |
| Status only | 4 | 5 | 0 | 19 | 17.4% | 100.0% | 0.0% |
| Stored JSON string equality | 23 | 1 | 4 | 0 | 100.0% | 85.2% | 80.0% |

## Case-level outcomes

| Case | Expected | Semantic | Expected difference found | Status only | Naive JSON |
| --- | --- | --- | --- | --- | --- |
| CLEAN | Clean | Clean | — | Clean | Clean |
| FIELD_ORDER | Clean | Clean | — | Clean | Regression |
| NUMERIC_FORMAT | Clean | Clean | — | Clean | Regression |
| TRACE_FIELD | Clean | Clean | — | Clean | Regression |
| CATALOG_REORDER | Clean | Clean | — | Clean | Regression |
| DISCOUNT_REDUCED | Regression | Regression | Yes | Clean | Regression |
| DISCOUNT_DOUBLED | Regression | Regression | Yes | Clean | Regression |
| QUANTITY_IGNORED | Regression | Regression | Yes | Clean | Regression |
| TAX_REMOVED | Regression | Regression | Yes | Clean | Regression |
| TAX_BEFORE_DISCOUNT | Regression | Regression | Yes | Clean | Regression |
| TAX_DOUBLED | Regression | Regression | Yes | Clean | Regression |
| TOTAL_ADDS_DISCOUNT | Regression | Regression | Yes | Clean | Regression |
| TOTAL_OMITS_TAX | Regression | Regression | Yes | Clean | Regression |
| ROUND_DOWN | Regression | Regression | Yes | Clean | Regression |
| CURRENCY_CHANGED | Regression | Regression | Yes | Clean | Regression |
| STOCK_PLUS_ONE | Regression | Regression | Yes | Clean | Regression |
| PRICE_PLUS_TEN | Regression | Regression | Yes | Clean | Regression |
| CATALOG_OMITS_PEN | Regression | Regression | Yes | Clean | Regression |
| CART_EMPTY_LINES | Regression | Regression | Yes | Clean | Regression |
| UNKNOWN_COUPON_ACCEPTED | Regression | Regression | Yes | Regression | Regression |
| INVALID_COUPON_STATUS | Regression | Regression | Yes | Regression | Regression |
| MISSING_STATUS_500 | Regression | Regression | Yes | Regression | Regression |
| VALIDATION_STATUS_422 | Regression | Regression | Yes | Regression | Regression |
| QUOTE_TOTAL_MISSING | Regression | Regression | Yes | Clean | Regression |
| QUOTE_TOTAL_STRING | Regression | Regression | Yes | Clean | Regression |
| PRODUCT_NAME_NULL | Regression | Regression | Yes | Clean | Regression |
| EXTRA_FIELD | Regression | Regression | Yes | Clean | Regression |
| NESTED_QUANTITY_STRING | Regression | Regression | Yes | Clean | Regression |
| CLEAN_TIMING | Clean | Clean | — | Clean | Clean |
| SLOW_QUOTE | Regression | Regression | Yes | Clean | Clean |

Timing controls: 1 detected delayed case(s), 0 clean timing false positive(s).
Timing cases are excluded from the functional confusion matrix.

## Measured replay throughput

| Requests | Replay workers | Replay ms | Pairs/s | Upstream requests/s | Baseline median / p95 ms | Candidate median / p95 ms |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 1 | 2376 | 42.09 | 84.18 | 9.0 / 11 | 9.0 / 14 |
| 100 | 4 | 1029 | 97.18 | 194.36 | 9.0 / 13 | 9.0 / 16 |
| 100 | 8 | 781 | 128.04 | 256.08 | 10.5 / 24 | 11.0 / 18 |
| 1000 | 4 | 8984 | 111.31 | 222.62 | 8.0 / 13 | 8.0 / 14 |
| 1000 | 8 | 6086 | 164.31 | 328.62 | 8.0 / 16 | 9.0 / 16 |

## Proxy capture overhead

| Measured latency | Median ms | p95 ms |
| --- | ---: | ---: |
| Direct (60 samples) | 14.364 | 37.621 |
| Proxied (60 samples) | 35.414 | 65.191 |
| Paired added latency (60 samples) | 19.556 | 45.516 |

## Capture workload throughput

| Requests | Capture workers | Capture duration ms | Captured requests/s |
| ---: | ---: | ---: | ---: |
| 100 | 8 | 1249 | 80.06 |
| 1000 | 8 | 7946 | 125.85 |

## Container memory snapshot

| Container | Memory usage / limit |
| --- | --- |
| rgevalbeff8aff094a4fa8898c3d2bb83264e8-baseline-1 | 270.7MiB / 7.603GiB |
| rgevalbeff8aff094a4fa8898c3d2bb83264e8-baseline-db-1 | 91.21MiB / 7.603GiB |
| rgevalbeff8aff094a4fa8898c3d2bb83264e8-candidate-1 | 269.6MiB / 7.603GiB |
| rgevalbeff8aff094a4fa8898c3d2bb83264e8-candidate-db-1 | 90.16MiB / 7.603GiB |
| rgevalbeff8aff094a4fa8898c3d2bb83264e8-engine-1 | 278.2MiB / 7.603GiB |
| rgevalbeff8aff094a4fa8898c3d2bb83264e8-rg-db-1 | 65.32MiB / 7.603GiB |

HTTP timings include client and local Docker/network overhead. Replay throughput counts successful pairs; each pair sends two upstream requests. This is one local run, not a production capacity claim.
