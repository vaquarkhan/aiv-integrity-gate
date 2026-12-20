# Proof: one year of Apache Iceberg pull requests

AIV ran all 23 gates, offline and with no model calls, on every `apache/iceberg` pull request created
2025-12-18 to 2026-12-18. AIV did not touch any Iceberg pull request. The labels in the report are the
labels AIV would apply.

**Open the report:** <https://vaquarkhan.github.io/aiv-integrity-gate/iceberg-proof/>

Every PR number in the report links to the pull request on GitHub, so you can check each finding.

## What is in this folder

| File | What it holds |
|------|---------------|
| `report.html` | The interactive report (same page as the link above). Tabs: Summary, Overview, Graphs, Hard Blocks, Missing Tests, Missing Intent, Smells, Review-Ready, All PRs. |
| `report.md` | The same headline tables in Markdown, plus every blocked PR. |
| `proof.json` | Headline counts behind every number in the report. |
| `per_pr_verdicts.csv` | One row per PR: link, outcome, AIV status, labels, blocking and advisory rules. |
| `calibration.json` | Before and after verdicts for every PR changed by the false-positive fixes below. |

## Headline (human PRs, bots kept separate)

- 3,767 of 3,785 PRs in the window were processed; 3,105 human PRs were scored.
- **Multi-smell (2+ smell gates)** flags 15.0% of PRs that were closed without merge, against 7.2% of merged PRs (2.1x).
- **Hard blocks** are rare: 0.7% of closed-unmerged PRs and 0.3% of merged PRs. The counts are small (8 and 5).
- Readiness labels (`needs-tests`, `needs-intent`) fire often on merged PRs too. They describe what a PR lacks; they are not a reject signal.

The report gives reviewer minutes as a formula (5, 10, or 15 minutes per PR) for a team to fill in. It is not a measured saving.

## Calibration: false positives this run found and fixed

The first full run blocked 41 human PRs that a committer later merged. Each one was opened and its cause fixed with a regression test:

| Area | False positive | Fix | Example |
|------|----------------|-----|---------|
| `syntax` | mkdocs YAML tags (`!ENV`, `!!python/name:`) reported as unparseable | Compose YAML without constructing objects | [#17398](https://github.com/apache/iceberg/pull/17398) |
| `test-adequacy` | Assertions in a same-file helper | Follow same-file helper calls | [#15818](https://github.com/apache/iceberg/pull/15818) |
| `test-adequacy` | Inherited `validate*` helpers | Count `validate*(` as verification | [#19464](https://github.com/apache/iceberg/pull/19464) |
| `test-adequacy` | Multi-line `@EnumSource(` read as the signature | Skip annotation continuation lines | [#19266](https://github.com/apache/iceberg/pull/19266) |
| `test-adequacy` | `@Disabled` empty override | Skip disabled tests | [#19039](https://github.com/apache/iceberg/pull/19039) |
| `invariant` | Deletion-only file scanned in full | No added lines means no added surface | [#18841](https://github.com/apache/iceberg/pull/18841) |
| bench harness | GitHub patch text shows `\u0000` as `\^@` | Restore `\uXXXX` before applying | [#18604](https://github.com/apache/iceberg/pull/18604) |

After the fixes: 85 blocked PRs became 17, and blocked-but-merged human PRs went from 41 to 5. The five that remain
add tests with no visible assertion in the test body (for example a no-throw smoke test); they are listed in the Hard Blocks tab.

The run used `aiv-cli` 3.0.1 plus these fixes, built from this repository. The fixes are not in a Maven Central release yet.

## Reproduce

See [`benchmarks/iceberg-1yr/README.md`](../../../benchmarks/iceberg-1yr/README.md).
