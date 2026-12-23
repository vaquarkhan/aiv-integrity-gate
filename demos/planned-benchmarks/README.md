# Planned benchmark datasets

Machine-readable manifest: [`datasets.json`](datasets.json). Tracking issue: [#116](https://github.com/vaquarkhan/aiv-integrity-gate/issues/116).

## Separation rule

Do not tune AIV on the 10,000-PR holdout and then report the same set as independent validation. Report each dataset separately and never pool them into one accuracy number:

1. **Historical regression and calibration (13,402 PRs):** Apache Airflow (9,375), Apache Iceberg (3,767), Apache Spark (260).
2. **Independent field holdout (10,000 PRs across 15 repositories):** Profile A (universal comparable) and Profile B (practical repo-aware), run on one immutable release (3.0.5+) with full base/head checkout.
3. **Mutation recall corpus (1,000 paired cases):** 10 defect/benign classes x 100 cases seeded into clean real PR contexts from the 15 repositories. Reported as **mutation recall**, not field recall.

## Independent holdout repositories (15 repos, 10,000 PRs)

| Ecosystem | Repository | PRs | Merged | Closed unmerged |
|---|---|---:|---:|---:|
| JVM | `apache/kafka` | 750 | 500 | 250 |
| JVM | `apache/flink` | 750 | 500 | 250 |
| JVM | `apache/beam` | 750 | 500 | 250 |
| JVM | `apache/arrow` | 500 | 350 | 150 |
| Python | `django/django` | 750 | 500 | 250 |
| Python | `pandas-dev/pandas` | 750 | 500 | 250 |
| Python | `fastapi/fastapi` | 500 | 350 | 150 |
| JS / TS | `nodejs/node` | 750 | 500 | 250 |
| JS / TS | `vercel/next.js` | 750 | 500 | 250 |
| JS / TS | `microsoft/vscode` | 750 | 500 | 250 |
| Go | `kubernetes/kubernetes` | 750 | 500 | 250 |
| Go | `prometheus/prometheus` | 500 | 350 | 150 |
| Rust / C / C++ | `rust-lang/rust` | 750 | 500 | 250 |
| Rust / C / C++ | `curl/curl` | 500 | 350 | 150 |
| Rust / C / C++ | `godotengine/godot` | 500 | 350 | 150 |

- **Phase 0 smoke test:** 15 x 50 = 750 PRs (<5% materialization/error rate required before Phase 1).
- **Phase 2 manual adjudication:** every hard block, every error, every unscored PR, every new rule combination, plus 15 x 100 = 1,500 random passes.
- **Sampling:** even by month across the most recent complete 12-month window; bots tracked as a separate cohort and capped at ~10-15% per repository.
