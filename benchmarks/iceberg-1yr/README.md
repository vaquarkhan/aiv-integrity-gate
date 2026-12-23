# Apache Iceberg 1-year benchmark

Scores every `apache/iceberg` pull request created 2025-12-18 to 2026-12-19 (UTC) with all 23 AIV gates,
offline, and builds a report where every PR number links to GitHub so a reader can check the finding.

Published report: <https://vaquarkhan.github.io/aiv-integrity-gate/iceberg-proof/>
Committed copy: [`demos/iceberg/proof-1yr/`](../../demos/iceberg/proof-1yr/)

## Files

| File | Purpose |
|------|---------|
| `fetch_iceberg_1yr.py` | Fetches the PR index and per-PR file patches with `gh` (writes `index.json`, `prs/`; not committed). |
| `score_iceberg_1yr.py` | Applies each stored patch onto its base files in a temp repo and runs `aiv-cli` with policy `benchmarks/industry-e2e/policy-23`. Resumable: appends to `results/rows.jsonl`. |
| `make_report.py` | Builds `report.html`, `report.md`, `proof.json`, `per_pr_verdicts.csv` (split into numbered parts when over 1.9 MB), and `calibration.json` from `rows.jsonl`. |
| `replay_missing_tests.py` | Replays `test-adequacy.missing-tests` with the 3.0.2 rules, once with only the PR's files and once with the repository tree at the PR base commit (needs `repo.git`). Writes `results/missing_tests_replay.json`, which `make_report.py` reads for the readiness replay table. |
| `debug_pr.py` | Re-runs one PR and prints the exact findings with the source lines around them: `python debug_pr.py 18604 syntax.parse`. |
| `dashboard.py` | Local live view while scoring (`http://127.0.0.1:8765/`). |
| `results/rows.jsonl` | One line per PR: outcome, AIV status, blocking and advisory rules. |
| `results/rows-rescored.jsonl` | PRs rescored after a fix; each line replaces the same PR in `rows.jsonl` when the report is built. `rows.jsonl` is over the 2 MiB file limit of AIV's own check, so it is not edited in place. |
| `results/calibration.json` | Before/after verdicts for every PR changed by the calibration fixes. |

## Reproduce

```bash
mvn -pl aiv-cli -am clean package -DskipTests
git clone --bare https://github.com/apache/iceberg.git benchmarks/iceberg-1yr/repo.git
python benchmarks/iceberg-1yr/fetch_iceberg_1yr.py
python benchmarks/iceberg-1yr/score_iceberg_1yr.py
python benchmarks/iceberg-1yr/replay_missing_tests.py
python benchmarks/iceberg-1yr/make_report.py
```

Build `aiv-cli` with `clean`: re-shading over an existing shaded jar keeps the old plugin classes.

## Other repositories and rescoring

The scripts read these environment variables, so the same code scores another repository.
[`benchmarks/airflow-6mo/run.ps1`](../airflow-6mo/run.ps1) uses them for the Apache Airflow 6-month report.

| Variable | Default | Meaning |
|----------|---------|---------|
| `AIV_BENCH_DIR` | this folder | Where `index.json`, `prs/`, `repo.git` and `results/` live. |
| `AIV_BENCH_REPO` | `apache/iceberg` | GitHub repository to fetch and link to. |
| `AIV_BENCH_SINCE` | `2025-12-18T00:00:00Z` | Earliest PR creation time. |
| `AIV_BENCH_PROJECT`, `AIV_BENCH_PERIOD`, `AIV_BENCH_PAGES_SLUG` | Iceberg values | Report title and Pages URL. |
| `AIV_BENCH_JAR`, `AIV_BENCH_CLI_LABEL` | `aiv-cli/target/aiv-cli-<pom version>.jar` (3.0.4 today) | The jar to run and how the report names it. |
| `AIV_BENCH_RESCORE` | unset | `error` rescores only the rows that ended in an error and writes them to `results/rows-rescored.jsonl`. |

`make_report.py` splits the per-PR CSV into `per_pr_verdicts-1.csv`, `per_pr_verdicts-2.csv`, and so on when it is over
1.9 MB, so every published file stays under the 2 MiB limit.
