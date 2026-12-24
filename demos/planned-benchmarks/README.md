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

## Validate and run

[`benchmarks/run_dataset.py`](../../benchmarks/run_dataset.py) checks every manifest against its schema and checks the counts: each repository's `pr_count` equals `merged + closed_unmerged`, each ecosystem's totals equal its repositories, `datasets.json` agrees with every ecosystem manifest, the mutation classes add up to `total_cases`, no repository appears twice, and the tables on this page match the manifests. CI runs the check on every pull request:

```bash
python benchmarks/run_dataset.py --manifest demos/planned-benchmarks/datasets.json --validate-only
```

To score the independent holdout suites, give it a released AIV JAR and an output folder. It needs `git`, `java` and an authenticated `gh`:

```bash
python benchmarks/run_dataset.py --manifest demos/planned-benchmarks/datasets.json \
  --jar aiv-cli.jar --output results/ --phase0          # phase 0 smoke: phase0_smoke_prs_per_repo PRs per repository
python benchmarks/run_dataset.py --manifest demos/planned-benchmarks/datasets.json \
  --jar aiv-cli.jar --output results/ --ecosystem python
```

For each repository the runner samples `merged` and `closed_unmerged` PRs from the 12 complete months before `--as-of` (default today), spread across months, with at most `bot_cap_ratio` of the sample from bot cohorts. It saves the sample to `results/<ecosystem>/<owner>__<repo>/selection.json`, so a rerun scores the same PRs. Each PR is checked out in a blobless clone under `results/.cache` and scored with `--diff <merge-base> --head <PR head>`. The JSON report goes to `reports/<number>.json`, and one row per PR goes to `results/<ecosystem>/results.jsonl` (`phase0.jsonl` for `--phase0`). A rerun skips PRs that are already there.

`results/<ecosystem>/summary.json` counts passed, advisory, blocked and error rows per repository, outcome and cohort, and records how many PRs were requested and found per repository. It does not compute precision; that needs the `ground_truth_labels` review first. `--phase0` exits 1 when no PR was scored or the error rate is above `phase0_max_error_rate`. By default AIV uses each repository's own base-branch `.aiv` policy, or the defaults when there is none. `--policy <dir>` copies a fixed policy into every checkout instead. `results/run.json` records the manifest and JAR SHA-256 and the `--as-of` date.

The mutation-recall and historical-regression manifests are validated here, but this runner does not score them.

## Rules

- Do not tune AIV on the 10,000-PR holdout and then report the same set as independent validation.
- Store each ecosystem's run output under `<folder>/results/` (with `<folder>/results/report.html`) so every ecosystem is validated independently.
- Report historical regression, independent field precision (Profile A vs Profile B), mutation recall, and production pilot outcomes separately.
