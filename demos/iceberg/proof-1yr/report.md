# AIV Integrity Gate: Apache Iceberg 1-Year Proof Report

- **Tool:** `aiv-cli 3.0.1 + calibration fixes from this run (shipped in 3.0.2)` (23-gate policy `benchmarks/industry-e2e/policy-23`, deterministic offline, zero LLM calls)
- **Corpus:** `apache/iceberg` PRs created `2025-12-18` to `2026-12-19` (3,785 in window, 3,767 processed: 3,314 human, 453 automated bot)
- **Interactive report (click any PR to check it on GitHub):** https://vaquarkhan.github.io/aiv-integrity-gate/iceberg-proof/
- **Full per-PR CSV:** `per_pr_verdicts.csv` (next to this file)

## 1. Executive Summary (Human PRs, Bots Isolated)

| Outcome | Human PRs | Blocked | Passed | Unscored | Error | Block rate (of scored) |
|---|---:|---:|---:|---:|---:|---:|
| merged | 1,693 | 5 | 1,561 | 111 | 16 | 0.3% |
| closed_unmerged | 1,135 | 8 | 1,070 | 49 | 8 | 0.7% |
| open | 486 | 4 | 465 | 11 | 6 | 0.9% |
| total | 3,314 | 17 | 3,096 | 171 | 30 | 0.5% |

## 2. 7-Bucket Mutually Exclusive Waterfall

| Bucket | Merged | Closed unmerged | Open | Median merge | Median close | Sample PRs |
|---|---:|---:|---:|---:|---:|---|
| 1. Automated bot | 371 | 82 | 0 | 2.3h | 25.7h (1.1d) | [#19505](https://github.com/apache/iceberg/pull/19505), [#19504](https://github.com/apache/iceberg/pull/19504), [#19503](https://github.com/apache/iceberg/pull/19503), [#19502](https://github.com/apache/iceberg/pull/19502), [#19501](https://github.com/apache/iceberg/pull/19501) |
| 2. Hard block (objective defect) | 5 | 8 | 4 | 21.6h | 921.1h (38.4d) | [#18688](https://github.com/apache/iceberg/pull/18688), [#18472](https://github.com/apache/iceberg/pull/18472), [#17200](https://github.com/apache/iceberg/pull/17200), [#17130](https://github.com/apache/iceberg/pull/17130), [#16323](https://github.com/apache/iceberg/pull/16323) |
| 3. Multi-smell advisory (>=2) | 112 | 162 | 55 | 85.0h (3.5d) | 1043.6h (43.5d) | [#19589](https://github.com/apache/iceberg/pull/19589), [#19548](https://github.com/apache/iceberg/pull/19548), [#19545](https://github.com/apache/iceberg/pull/19545), [#19515](https://github.com/apache/iceberg/pull/19515), [#19396](https://github.com/apache/iceberg/pull/19396) |
| 4. Tangled / high-effort scope | 257 | 156 | 80 | 118.7h (4.9d) | 1009.4h (42.1d) | [#19592](https://github.com/apache/iceberg/pull/19592), [#19591](https://github.com/apache/iceberg/pull/19591), [#19590](https://github.com/apache/iceberg/pull/19590), [#19584](https://github.com/apache/iceberg/pull/19584), [#19582](https://github.com/apache/iceberg/pull/19582) |
| 5. Clean (self-declared AI use) | 211 | 223 | 129 | 110.6h (4.6d) | 1110.7h (46.3d) | [#19599](https://github.com/apache/iceberg/pull/19599), [#19598](https://github.com/apache/iceberg/pull/19598), [#19577](https://github.com/apache/iceberg/pull/19577), [#19576](https://github.com/apache/iceberg/pull/19576), [#19574](https://github.com/apache/iceberg/pull/19574) |
| 6. Clean standard / fast-track | 981 | 529 | 201 | 50.8h (2.1d) | 930.2h (38.8d) | [#19602](https://github.com/apache/iceberg/pull/19602), [#19601](https://github.com/apache/iceberg/pull/19601), [#19596](https://github.com/apache/iceberg/pull/19596), [#19594](https://github.com/apache/iceberg/pull/19594), [#19593](https://github.com/apache/iceberg/pull/19593) |
| 7. Unscored / error | 127 | 57 | 17 | 24.0h | 923.5h (38.5d) | [#19597](https://github.com/apache/iceberg/pull/19597), [#19579](https://github.com/apache/iceberg/pull/19579), [#19571](https://github.com/apache/iceberg/pull/19571), [#19563](https://github.com/apache/iceberg/pull/19563), [#19551](https://github.com/apache/iceberg/pull/19551) |

## 3. Reviewer-Time Sensitivity (Parameterized)

| Scope | Flagged closed-unmerged PRs | @ 5 min/PR | @ 10 min/PR | @ 15 min/PR |
|---|---:|---:|---:|---:|
| Hard-blocked (`aiv:needs-fix`) | 8 | 0.7 hrs | 1.3 hrs | 2.0 hrs |
| All not-review-ready (`needs-fix`/`tests`/`intent`/`issue`) | 816 | 68.0 hrs | 136.0 hrs | 204.0 hrs |

## 4. Every Blocked PR

| PR | Outcome | AIV labels | What AIV found | Title |
|---|---|---|---|---|
| [#18688](https://github.com/apache/iceberg/pull/18688) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Spark: Handle column inspection and analysis commands for V2 views |
| [#18472](https://github.com/apache/iceberg/pull/18472) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Core: Use the scan filter when a REST scan task omits residual-filter |
| [#17200](https://github.com/apache/iceberg/pull/17200) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Flink: Support local-timestamp-* in Avro<->RowData converters |
| [#17130](https://github.com/apache/iceberg/pull/17130) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | [Auto-fix] Core: Z-order byte encoding for floating-point values is not order-preserving |
| [#16323](https://github.com/apache/iceberg/pull/16323) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Flink: Nanosecond gaps in SortKeySerializer and ColumnStatsWatermarkExtractor for 1.20 |
| [#16322](https://github.com/apache/iceberg/pull/16322) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Flink: Nanosecond gaps in SortKeySerializer and ColumnStatsWatermarkExtractor for v2.0 |
| [#16268](https://github.com/apache/iceberg/pull/16268) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Flink: Nanosecond gaps in SortKeySerializer and ColumnStatsWatermarkExtractor |
| [#16209](https://github.com/apache/iceberg/pull/16209) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Flink: Backport: Dynamic sink options to be configurable in SQL |
| [#16133](https://github.com/apache/iceberg/pull/16133) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | #15510 Parquet: Support row group skipping for shredded variant columns |
| [#16054](https://github.com/apache/iceberg/pull/16054) | open | `aiv:needs-fix` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Core: Implement LZ4 frame compression for Puffin format |
| [#15894](https://github.com/apache/iceberg/pull/15894) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.merge-conflict); Syntax/parse error in changed source file | Core: Fix InMemoryLockManager shared scheduler shutdown |
| [#15780](https://github.com/apache/iceberg/pull/15780) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Flink: SQL: Make Dynamic sink options to be configurable in SQL |
| [#15445](https://github.com/apache/iceberg/pull/15445) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | PoC: Introduce column update metadata |
| [#15385](https://github.com/apache/iceberg/pull/15385) | open | `aiv:needs-fix` | Added test has no assertion | Spark: Support variant_get predicate pushdown for file skipping |
| [#15379](https://github.com/apache/iceberg/pull/15379) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | [FLINK] Fix s3 IO unclosed instance  |
| [#15183](https://github.com/apache/iceberg/pull/15183) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.merge-conflict); Syntax/parse error in changed source file | [FLINK] Implement Iceberg lookup join functionality, and source code and junit test code. |
| [#14929](https://github.com/apache/iceberg/pull/14929) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Implement in-memory test harness for IRC Events REST endpoint |

## 5. Calibration: False Positives Found in This Run and Fixed

| | Before fixes | After fixes |
|---|---:|---:|
| Hard-blocked PRs (all) | 85 | 17 |
| Human PRs blocked but merged | 41 | 5 |
| Human PRs blocked and closed unmerged | 29 | 8 |

| Area | False positive | Fix | Example PR |
|---|---|---|---|
| syntax | YAML with application tags (mkdocs `!ENV`, `!!python/name:`) reported as unparseable | Compose YAML without constructing objects; any tag is accepted | [#17398](https://github.com/apache/iceberg/pull/17398) |
| test-adequacy | Test delegates its assertions to a helper in the same file | Follow same-file helper calls (fixed point) before flagging | [#15818](https://github.com/apache/iceberg/pull/15818) |
| test-adequacy | Test calls an inherited `validate*` helper (`writeAndValidate`, `validateTaskScanResiduals`) | Count `validate*(` calls as verification | [#19464](https://github.com/apache/iceberg/pull/19464) |
| test-adequacy | Multi-line annotation such as `@EnumSource(` read as the test signature | Skip annotation continuation lines by parenthesis depth | [#19266](https://github.com/apache/iceberg/pull/19266) |
| test-adequacy | `@Disabled` / `@Ignore` empty override flagged | Skip disabled tests | [#19039](https://github.com/apache/iceberg/pull/19039) |
| invariant | Deletion-only change scanned pre-existing text (a masked email address in a docstring) | A file in the diff with no added lines has no added surface | [#18841](https://github.com/apache/iceberg/pull/18841) |
| bench harness | GitHub REST `patch` renders Java `\u0000` as `\^@`, so applied files did not parse | Map caret notation back to `\uXXXX` before applying the patch | [#18604](https://github.com/apache/iceberg/pull/18604) |
| doc-integrity | A Markdown link that is not a valid Windows path (`\\Footnotes`, `[https://...`) stopped the run with exit code 2 | Skip text that cannot be a file path; 8 PRs rescored | [#19221](https://github.com/apache/iceberg/pull/19221) |

Every PR whose verdict changed (78) is listed in `calibration.json`.

## Why Some PRs Were Not Scored

| Reason | Meaning | PRs |
|---|---|---:|
| `patch_apply_empty` | GitHub patch did not apply to the stored base files (the PR changes nothing the harness can rebuild) | 105 |
| `missing_base_files` | A changed file was missing at the recorded base commit, so the base could not be rebuilt | 58 |
| `timeout` | The run exceeded the harness limit of 120 seconds per PR on a shared machine | 30 |
| `no_text_patch` | GitHub returned no text patch (binary files or a diff too large for the API) | 8 |

## Readiness After the 3.0.2 Calibration (Replayed)

| Label | Human, as reported | Human, 3.0.2 defaults | Human, 3.0.2 in a full checkout | Human, full checkout + allow_area_prefixes | Bot, as reported | Bot, 3.0.2 defaults |
|---|---:|---:|---:|---:|---:|---:|
| aiv:review-ready | 774 (24.9%) | 873 (28.0%) | 1,019 (32.7%) | 1,354 (43.5%) | 0 (0.0%) | 435 (96.0%) |
| aiv:needs-intent | 1,340 (43.0%) | 1,340 (43.0%) | 1,340 (43.0%) | 997 (32.0%) | 453 (100.0%) | 18 (4.0%) |
| aiv:needs-tests | 1,824 (58.6%) | 1,703 (54.7%) | 1,501 (48.2%) | 1,501 (48.2%) | 0 (0.0%) | 0 (0.0%) |
| aiv:needs-fix | 17 (0.5%) | 17 (0.5%) | 17 (0.5%) | 17 (0.5%) | 0 (0.0%) | 0 (0.0%) |
