# Stage 11 measured security and replay benchmark

Run date: 22 December 2026. Successful local integration verification associated with commit `b4f78e5`. Data transcribed from the successful terminal output for `python scripts/verify_stage11.py --requests 1000 --trials 2`. The original generated benchmark.json and benchmark.csv remain available locally under the run's ignored report directory. Values here are wall-clock replay throughput; the source terminal reports three decimal places.

## Workload

- Two independently isolated, clean Python library API instances and one PostgreSQL recording/replay database.
- 1,000 recorded pairs per trial, four worker counts, two trials each.
- Alternating worker-count order after a separate warm-up; functional gates required to pass for every trial.
- Windows laptop with Docker Desktop. These are synthetic workload results from one local environment, not production capacity.

| Workers | Trial 1 pairs/s | Trial 2 pairs/s | Median pairs/s | Speedup vs 1 worker |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 108.473 | 150.286 | 129.38 | 1.00× |
| 4 | 218.389 | 275.895 | 247.14 | 1.91× |
| 8 | 273.538 | 320.832 | 297.19 | 2.30× |
| 16 | 296.624 | 309.259 | 302.94 | 2.34× |

- 8/8 benchmark trials passed; 8,000/8,000 successful pairs, zero failed or skipped pairs.
- 16,000 successful upstream HTTP exchanges across those trials (excludes warm-up, capture and security checks).
- Maximum observed single-trial throughput: 320.832 pairs/s, at eight workers, or 641.664 upstream exchanges/s. Median throughput was highest at 16 workers.
- Median values are averages of the two measured trials; two trials are insufficient to establish a robust production performance distribution.
- The earlier shop benchmark uses a different target/workload and timing boundary; do not combine the rates into a direct speedup claim across stages.

## Security check groups

All seven passed in the same run:
1. Missing, wrong and duplicate control keys denied.
2. Recording, capture and replay require a key when configured.
3. Exact route and HTTP method allowlist enforced.
4. Request size and GET body limits enforced.
5. Query values redacted; control key not persisted.
6. Sealed session and worker bounds enforced.
7. Report authentication, no-store response header and no upstream key forwarding verified.

These are targeted synthetic integration checks, not a penetration test or proof of production readiness. The optional single-operator key does not provide TLS, multi-user authorization or rate limiting.

## Reproduce

```powershell
python .\scripts\verify_stage11.py --requests 1000 --trials 2
```

See [hardening methodology](hardening.md), [the separate functional evaluation](evaluation-results.md) and [independent API integration](external-api.md).
