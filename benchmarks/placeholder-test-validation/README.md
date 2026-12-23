# `invariant.placeholder-test`: string literal fix, before and after

`invariant.placeholder-test` blocks test files that add a tautology (`assertTrue(true)`, `assertEquals(true, true)`, `expect(true).toBe(true)`, Python `assert True`). Before this fix the pattern was case-insensitive and ran on raw lines, so the text `"assert true"` inside a string matched Python's `assert True`. The fix blanks string literals and comments before matching and makes the pattern case-sensitive.

- Before: `main` at `f5a1f398` (aiv-cli 3.0.3 plus unreleased fixes).
- After: the same code plus this fix.
- Date: 2026-12-22.
- Method: [`compare_prs.py`](compare_prs.py) fetches each PR's changed files and patches from GitHub, builds one `aiv verify` request, and runs both jars on it in an empty workspace with the default policy. Both jars get identical input.

## PRs the rule blocked

These are every real PR in which `invariant.placeholder-test` fired in our runs: the two Spark PRs reported from the 260-PR Spark run, and the three hits in the stored benchmark sets under `benchmarks/industry-e2e/`.

| PR | Flagged line | Before | After | Assessment |
| --- | --- | --- | --- | --- |
| [apache/spark#60559](https://github.com/apache/spark/pull/60559) | `Seq("raise error", "assert true", ...)` and `case "assert true" =>` | block | pass | False positive, removed. The text names a test scenario. |
| [apache/spark#61550](https://github.com/apache/spark/pull/61550) | same lines (backport of #60559) | block | pass | False positive, removed. |
| [apache/kafka#22464](https://github.com/apache/kafka/pull/22464) | `assertTrue(true);` | block | block | True positive, kept. |
| [apache/airflow#58111](https://github.com/apache/airflow/pull/58111) | `assert True` | block | block | True positive, kept. |
| [apache/airflow#59167](https://github.com/apache/airflow/pull/59167) | `assert True, "Function completed without crashing"` | block | block | True positive, kept. |

In all five PRs no other finding changed.

## Unchanged PRs

- 25 recent Apache Spark PRs that change test files (#61570 to #61713, listed below): all pass before and after, with identical findings.
- The Apache Airflow 6-month and Apache Iceberg 1-year result sets contain no `invariant.placeholder-test` finding. The fix only narrows this rule, so their verdicts cannot change.

Spark sample: 61713, 61708, 61703, 61698, 61697, 61694, 61681, 61679, 61673, 61628, 61627, 61623, 61621, 61618, 61611, 61603, 61602, 61601, 61597, 61593, 61592, 61590, 61574, 61573, 61570.

## Limits

- The full 260-PR Spark set was not re-run here. The two PRs it reported are re-run above, and the 25-PR sample checks that ordinary Spark PRs are unaffected.
- A tautology written inside a string (for example generated test code in a fixture) is no longer reported. That is intended: it is not executed.
- Scala's `assert(true)` is not in the pattern, before or after.
- The workspace holds only each PR's changed files, so gates that read the rest of a repository see less than a full checkout. This does not affect `invariant.placeholder-test`, which reads only the changed file.

## Reproduce

```bash
python compare_prs.py BEFORE.jar AFTER.jar apache/spark 60559 61550
python compare_prs.py BEFORE.jar AFTER.jar apache/kafka 22464
python compare_prs.py BEFORE.jar AFTER.jar apache/airflow 58111 59167
```

Requires `gh` (authenticated), Java 17 or later, and Python 3.
