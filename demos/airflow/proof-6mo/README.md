# Proof: six months of Apache Airflow pull requests

AIV ran all 23 gates, offline and with no model calls, on every `apache/airflow` pull request created
2026-06-19 to 2026-12-19 (UTC). AIV did not touch any Airflow pull request. The labels in the report are the
labels AIV would apply.

**Open the report:** <https://vaquarkhan.github.io/aiv-integrity-gate/airflow-proof/>

Every PR number in the report links to the pull request on GitHub, so you can check each finding.

## What is in this folder

| File | What it holds |
|------|---------------|
| `report.html` | The interactive report (same page as the link above). Tabs: Summary, Overview, Graphs, Hard Blocks, Missing Tests, Missing Intent, Smells, Review-Ready, All PRs. |
| `report.md` | The same headline tables in Markdown, plus every blocked PR. |
| `proof.json` | Headline counts behind every number in the report. |
| `per_pr_verdicts-1.csv`, `per_pr_verdicts-2.csv` | One row per PR: link, outcome, AIV status, labels, blocking and advisory rules. The file is split in two so each part stays under 2 MiB; both parts have the header row. |

## Headline (human PRs, bots kept separate)

- 9,375 of the 9,377 PRs in the window were processed: 7,668 human and 1,707 bot. 7,049 human PRs were scored: 6,852 passed and 197 blocked.
- **Multi-smell (2+ smell gates)** flags 8.3% of human PRs that were closed without merge (117 of 1,403), against 4.7% of merged PRs (214 of 4,559), about 1.8x.
- **Hard blocks do not separate merged from closed PRs here:** 2.6% of closed-unmerged PRs (36) and 2.7% of merged PRs (123).
- Readiness labels (`needs-tests`, `needs-intent`) fire often on merged PRs too. They describe what a PR lacks; they are not a reject signal.

The report gives reviewer minutes as a formula (5, 10, or 15 minutes per PR) for a team to fill in. It is not a measured saving.

## Not calibrated for Airflow

The Iceberg run was followed by a calibration pass: every blocked PR that a committer merged was opened, and each
false positive was fixed with a regression test. That pass has not been done for Airflow. The 123 blocked human PRs
that were merged have not been reviewed one by one, and some are likely false positives. The most frequent blocking
rules are `test-adequacy.assertion-free-test`, `syntax.parse`, `dependency.unresolved-python-import` and
`syntax.unverified`. Treat the Hard Blocks tab as a list to check, not as confirmed defects.

## Why some PRs have no verdict

| Reason | PRs |
|--------|----:|
| A changed file was missing at the recorded base commit, so the harness could not rebuild the base | 652 |
| A changed file is over 2 MiB (mostly a regenerated `uv.lock`); aiv-cli stops with exit code 3 instead of skipping it | 271 |
| The GitHub patch did not apply to the stored base files | 241 |
| The run went over the harness limit of 120 seconds per PR | 63 |
| GitHub returned no text patch | 22 |

This run also found a bug: on two PRs (#69202 and #74848) the `dependency` gate crashed on a relative import such as
`from .. import Self` (exit code 2). The fix shipped in 3.0.3, and both PRs now pass.
The 2 MiB limit is a deliberate input cap. Whether aiv-cli should skip such files instead of stopping is an open decision.

## Which build produced these numbers

The full run used `aiv-cli` 3.0.1 plus the Iceberg calibration fixes, built from this repository. Those fixes ship in
3.0.2 on Maven Central. The 384 rows that ended in an error were then rescored with the released 3.0.2 jar: 48 finished
(44 passed, 4 blocked) and 336 still ended in an error. The 2 rows that crashed were rescored with the released 3.0.3
jar and passed, so 334 rows end in an error for the reasons above. The rescored rows are in
[`benchmarks/airflow-6mo/results/rows-rescored.jsonl`](../../../benchmarks/airflow-6mo/results/rows-rescored.jsonl).

A full rescore of all 384 error rows with 3.0.3 changed only those 2 crash rows for code reasons. Because the machine
was busy, it also moved 7 rows between finished and timed out, and 9 rows with a file over 2 MiB timed out before
reaching that check. Those timing changes are not used here.

## Readiness labels: replay with the 3.0.2 defaults

The Summary tab has a replay table. This harness rebuilds only the files a PR touches, so `missing-tests` cannot see a
test that already exists elsewhere in the repository. Looked up in the repository tree at each PR's base commit, as a
CI checkout would, human `aiv:needs-tests` drops from 2,794 to 1,724 of 7,049 scored PRs.

## Reproduce

```powershell
git clone --bare https://github.com/apache/airflow.git benchmarks/airflow-6mo/repo.git
./benchmarks/airflow-6mo/run.ps1            # fetch, score, report
```

The scripts are the Iceberg ones in [`benchmarks/iceberg-1yr/`](../../../benchmarks/iceberg-1yr/README.md);
`run.ps1` points them at Airflow with `AIV_BENCH_*` environment variables. To rescore error rows with another jar, set
`AIV_BENCH_JAR`, `AIV_BENCH_CLI_LABEL` and `AIV_BENCH_RESCORE=error`, then run `run.ps1 score` and `run.ps1 report`.
