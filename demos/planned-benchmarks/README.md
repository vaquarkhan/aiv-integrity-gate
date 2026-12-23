# Planned benchmark datasets

Top-level index: [`datasets.json`](datasets.json). Tracking issue: [#116](https://github.com/vaquarkhan/aiv-integrity-gate/issues/116).

Each ecosystem lives in its own folder with its own `dataset.json` and future `results/` directory so runs and reports stay independent and can be validated separately.

## Per-ecosystem holdout folders (15 repos, 10,000 PRs)

| Folder | Ecosystem | Repositories | PRs | Manifest |
|---|---|---|---:|---|
| `jvm/` | Java, Scala, and JVM | `apache/kafka`, `apache/flink`, `apache/beam`, `apache/arrow` | 2,750 | [`jvm/dataset.json`](jvm/dataset.json) |
| `python/` | Python | `django/django`, `pandas-dev/pandas`, `fastapi/fastapi` | 2,000 | [`python/dataset.json`](python/dataset.json) |
| `js-ts/` | JavaScript and TypeScript | `nodejs/node`, `vercel/next.js`, `microsoft/vscode` | 2,250 | [`js-ts/dataset.json`](js-ts/dataset.json) |
| `go/` | Go | `kubernetes/kubernetes`, `prometheus/prometheus` | 1,250 | [`go/dataset.json`](go/dataset.json) |
| `rust-c-cpp/` | Rust, C, and C++ | `rust-lang/rust`, `curl/curl`, `godotengine/godot` | 1,750 | [`rust-c-cpp/dataset.json`](rust-c-cpp/dataset.json) |

## Separate suites (never pooled with the holdout)

| Folder | Purpose | Size | Manifest |
|---|---|---:|---|
| `mutation-recall/` | Seeded paired defect/benign corpus (10 classes x 100) | 1,000 cases | [`mutation-recall/dataset.json`](mutation-recall/dataset.json) |
| `historical-regression/` | Existing Airflow, Iceberg, and Spark regression sets | 13,402 PRs | [`historical-regression/dataset.json`](historical-regression/dataset.json) |

## Rules

- Do not tune AIV on the 10,000-PR holdout and then report the same set as independent validation.
- Store each ecosystem's run output under `<folder>/results/` (with `<folder>/results/report.html`) so every ecosystem is validated independently.
- Report historical regression, independent field precision (Profile A vs Profile B), mutation recall, and production pilot outcomes separately.
