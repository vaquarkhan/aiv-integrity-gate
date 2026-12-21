# AIV Integrity Gate: Apache Airflow 6-Month Proof Report

- **Tool:** `aiv-cli 3.0.1 + Iceberg calibration fixes; error rows rescored with aiv-cli 3.0.2` (23-gate policy `benchmarks/industry-e2e/policy-23`, deterministic offline, zero LLM calls)
- **Corpus:** `apache/airflow` PRs created `2026-06-19` to `2026-12-19` (9,377 in window, 9,375 processed: 7,668 human, 1,707 automated bot)
- **Interactive report (click any PR to check it on GitHub):** https://vaquarkhan.github.io/aiv-integrity-gate/airflow-proof/
- **Full per-PR CSV:** `per_pr_verdicts-1.csv`, `per_pr_verdicts-2.csv` (next to this file)

## 1. Executive Summary (Human PRs, Bots Isolated)

| Outcome | Human PRs | Blocked | Passed | Unscored | Error | Block rate (of scored) |
|---|---:|---:|---:|---:|---:|---:|
| merged | 5,038 | 123 | 4,436 | 257 | 222 | 2.7% |
| closed_unmerged | 1,502 | 36 | 1,367 | 44 | 55 | 2.6% |
| open | 1,128 | 38 | 1,047 | 5 | 38 | 3.5% |
| total | 7,668 | 197 | 6,850 | 306 | 315 | 2.8% |

## 2. 7-Bucket Mutually Exclusive Waterfall

| Bucket | Merged | Closed unmerged | Open | Median merge | Median close | Sample PRs |
|---|---:|---:|---:|---:|---:|---|
| 1. Automated bot | 1,409 | 286 | 12 | 6.3h | 60.2h (2.5d) | [#79406](https://github.com/apache/airflow/pull/79406), [#79384](https://github.com/apache/airflow/pull/79384), [#79373](https://github.com/apache/airflow/pull/79373), [#79372](https://github.com/apache/airflow/pull/79372), [#79371](https://github.com/apache/airflow/pull/79371) |
| 2. Hard block (objective defect) | 123 | 36 | 38 | 52.3h (2.2d) | 897.9h (37.4d) | [#79420](https://github.com/apache/airflow/pull/79420), [#79418](https://github.com/apache/airflow/pull/79418), [#79352](https://github.com/apache/airflow/pull/79352), [#79313](https://github.com/apache/airflow/pull/79313), [#79302](https://github.com/apache/airflow/pull/79302) |
| 3. Multi-smell advisory (>=2) | 214 | 117 | 65 | 121.2h (5.1d) | 381.1h (15.9d) | [#79349](https://github.com/apache/airflow/pull/79349), [#79332](https://github.com/apache/airflow/pull/79332), [#79318](https://github.com/apache/airflow/pull/79318), [#79289](https://github.com/apache/airflow/pull/79289), [#79262](https://github.com/apache/airflow/pull/79262) |
| 4. Tangled / high-effort scope | 769 | 226 | 234 | 84.7h (3.5d) | 570.2h (23.8d) | [#79424](https://github.com/apache/airflow/pull/79424), [#79416](https://github.com/apache/airflow/pull/79416), [#79414](https://github.com/apache/airflow/pull/79414), [#79411](https://github.com/apache/airflow/pull/79411), [#79408](https://github.com/apache/airflow/pull/79408) |
| 5. Clean (self-declared AI use) | 2,710 | 707 | 565 | 33.9h (1.4d) | 389.4h (16.2d) | [#79423](https://github.com/apache/airflow/pull/79423), [#79422](https://github.com/apache/airflow/pull/79422), [#79421](https://github.com/apache/airflow/pull/79421), [#79419](https://github.com/apache/airflow/pull/79419), [#79412](https://github.com/apache/airflow/pull/79412) |
| 6. Clean standard / fast-track | 743 | 317 | 183 | 30.5h (1.3d) | 564.5h (23.5d) | [#79417](https://github.com/apache/airflow/pull/79417), [#79415](https://github.com/apache/airflow/pull/79415), [#79413](https://github.com/apache/airflow/pull/79413), [#79404](https://github.com/apache/airflow/pull/79404), [#79397](https://github.com/apache/airflow/pull/79397) |
| 7. Unscored / error | 479 | 99 | 43 | 16.6h | 65.2h (2.7d) | [#79410](https://github.com/apache/airflow/pull/79410), [#79393](https://github.com/apache/airflow/pull/79393), [#79356](https://github.com/apache/airflow/pull/79356), [#79337](https://github.com/apache/airflow/pull/79337), [#79336](https://github.com/apache/airflow/pull/79336) |

## 3. Reviewer-Time Sensitivity (Parameterized)

| Scope | Flagged closed-unmerged PRs | @ 5 min/PR | @ 10 min/PR | @ 15 min/PR |
|---|---:|---:|---:|---:|
| Hard-blocked (`aiv:needs-fix`) | 36 | 3.0 hrs | 6.0 hrs | 9.0 hrs |
| All not-review-ready (`needs-fix`/`tests`/`intent`/`issue`) | 763 | 63.6 hrs | 127.2 hrs | 190.8 hrs |

## 4. Every Blocked PR

| PR | Outcome | AIV labels | What AIV found | Title |
|---|---|---|---|---|
| [#79420](https://github.com/apache/airflow/pull/79420) | open | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Report skipped tasks and signal retries before draining log sockets |
| [#79418](https://github.com/apache/airflow/pull/79418) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Recover deadline callbacks whose token was used but never started |
| [#79406](https://github.com/apache/airflow/pull/79406) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | [v3-4-test] Fix Import Variables modal overflow on narrow viewports (#79302) |
| [#79384](https://github.com/apache/airflow/pull/79384) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Upgrade important CI environment |
| [#79373](https://github.com/apache/airflow/pull/79373) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Bump the 3-4-core-ui-package-updates group across 1 directory with 25 updates |
| [#79352](https://github.com/apache/airflow/pull/79352) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Speed up serialization of Dags with task params |
| [#79313](https://github.com/apache/airflow/pull/79313) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add setup and teardown tasks to the TypeScript SDK |
| [#79302](https://github.com/apache/airflow/pull/79302) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Fix Import Variables modal overflow on narrow screens |
| [#79277](https://github.com/apache/airflow/pull/79277) | open | `aiv:needs-fix` | Added test has no assertion | Import Dataproc types only where the OpenLineage helpers use them |
| [#79233](https://github.com/apache/airflow/pull/79233) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Move the UI theme's colors and recipes into Flo |
| [#79220](https://github.com/apache/airflow/pull/79220) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Keep JSON-safe user_defined_macros in the serialized Dag |
| [#79141](https://github.com/apache/airflow/pull/79141) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Reject async functions in `@task.agent` and the `@task.llm*` decorators |
| [#79132](https://github.com/apache/airflow/pull/79132) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Fix DataTable header overlap on narrow viewports |
| [#79100](https://github.com/apache/airflow/pull/79100) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Remove unneeded double casts from the TypeScript SDK |
| [#79071](https://github.com/apache/airflow/pull/79071) | open | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Report task failure and retry before draining log sockets |
| [#79029](https://github.com/apache/airflow/pull/79029) | merged | `aiv:needs-fix` | Syntax/parse error in changed source file | Make deferrable operators findable in registry search |
| [#78983](https://github.com/apache/airflow/pull/78983) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Keep the FAB Security pages in sync with the UI theme |
| [#78980](https://github.com/apache/airflow/pull/78980) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Fix SIGQUIT handler reentering BufferedWriter on backed-up stdout |
| [#78975](https://github.com/apache/airflow/pull/78975) | open | `aiv:needs-fix` | Added test has no assertion | Validate date params against other params when a Dag run is created |
| [#78954](https://github.com/apache/airflow/pull/78954) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Make durable operators and durable execution page searchable in registry |
| [#78952](https://github.com/apache/airflow/pull/78952) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Fix Dag processors crashing when they add the same new bundle (#77928) |
| [#78946](https://github.com/apache/airflow/pull/78946) | open | `aiv:needs-fix` | Syntax/parse error in changed source file; syntax.unverified | TS SDK: Reject fractional task concurrency limits in TypeScript Dags |
| [#78879](https://github.com/apache/airflow/pull/78879) | merged | `aiv:needs-fix` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Run core tests and mypy when uv lock changes (#77586) |
| [#78869](https://github.com/apache/airflow/pull/78869) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Lock pending ExecutorCallbacks with skip_locked and batch DagRun lookup |
| [#78859](https://github.com/apache/airflow/pull/78859) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Fix Sentry before_send and transport dotted-path config resolution in… (#69504) |
| [#78857](https://github.com/apache/airflow/pull/78857) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Resolve Breeze provider tests relative to the checkout (#78482) |
| [#78855](https://github.com/apache/airflow/pull/78855) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Keep other projects' Docker containers when running breeze cleanup (#78360) |
| [#78697](https://github.com/apache/airflow/pull/78697) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Syntax/parse error in changed source file; syntax.unverified | TS SDK: Add display names and task group options |
| [#78686](https://github.com/apache/airflow/pull/78686) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Airflow 3.4.1 has been released |
| [#78644](https://github.com/apache/airflow/pull/78644) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Compare the performance harness against a base checkout |
| [#78621](https://github.com/apache/airflow/pull/78621) | merged | `aiv:needs-fix` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Keep the in-process Execution API between airflow-core tests (#78613) |
| [#78608](https://github.com/apache/airflow/pull/78608) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Render `SandboxSpec.env` values at run time in `SandboxToolset` |
| [#78607](https://github.com/apache/airflow/pull/78607) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Backport the durable reconnect decision to Airflow 3.3 and 3.4 |
| [#78595](https://github.com/apache/airflow/pull/78595) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Upgrade important CI environment |
| [#78586](https://github.com/apache/airflow/pull/78586) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Fail executor callbacks stuck in queued past the queued timeout |
| [#78568](https://github.com/apache/airflow/pull/78568) | open | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add Flo, the UI's layer over Chakra, with a boundary lint rule |
| [#78567](https://github.com/apache/airflow/pull/78567) | open | `aiv:needs-fix` | Potential secret or credential in diff (security.assigned-secret) | Mask secrets in Airflow core logs and supervisor stdout |
| [#78550](https://github.com/apache/airflow/pull/78550) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Drop the llamaindex/openai extras conflict and require openai 3 |
| [#78515](https://github.com/apache/airflow/pull/78515) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Keep Edge workers and task tracking alive through API outages |
| [#78430](https://github.com/apache/airflow/pull/78430) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Upgrade important CI environment |
| [#78378](https://github.com/apache/airflow/pull/78378) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Let a Dag move to another bundle once its old bundle drops it |
| [#78286](https://github.com/apache/airflow/pull/78286) | open | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Move LocalFilesystemToADLSOperator and ADLSDeleteOperator to ADLS Gen2 |
| [#78264](https://github.com/apache/airflow/pull/78264) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Reject SQL comments and Unicode-escaped identifiers in validate_sql |
| [#78203](https://github.com/apache/airflow/pull/78203) | open | `aiv:needs-fix` | Potential secret or credential in diff (security.private-key) | Fix SFTP provider private key handling by encoding content as bytes |
| [#78180](https://github.com/apache/airflow/pull/78180) | open | `aiv:needs-fix` | Added test has no assertion | Fix run_with_db_retries rejecting Tenacity keyword overrides |
| [#78039](https://github.com/apache/airflow/pull/78039) | merged | `aiv:needs-fix` | Added test has no assertion | [v3-4-test] Speed up Execution API asset-event responses (#76024) |
| [#78030](https://github.com/apache/airflow/pull/78030) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import); Added test has no assertion | Run Dags locally from their source files |
| [#77952](https://github.com/apache/airflow/pull/77952) | open | `aiv:needs-fix`, `aiv:needs-intent` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Add Calendar Manager provider |
| [#77869](https://github.com/apache/airflow/pull/77869) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Give each Python sidecar call its own timeout, fallback and error code |
| [#77859](https://github.com/apache/airflow/pull/77859) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Keep the scheduler running when a missed deadline cannot be handled |
| [#77776](https://github.com/apache/airflow/pull/77776) | open | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Let `SQLToolset` restrict which columns a query may read |
| [#77691](https://github.com/apache/airflow/pull/77691) | merged | `aiv:needs-fix` | Added test has no assertion | Restart airflow standalone components that exit |
| [#77663](https://github.com/apache/airflow/pull/77663) | merged | `aiv:needs-fix` | Syntax/parse error in changed source file | TS SDK: Export entry points under the default condition |
| [#77566](https://github.com/apache/airflow/pull/77566) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Let Dag authors choose the folder a Dag is grouped under |
| [#77521](https://github.com/apache/airflow/pull/77521) | merged | `aiv:needs-fix` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Raise the FAB provider minimum to 3.10.2 for Dag permission sync (#76509) |
| [#77494](https://github.com/apache/airflow/pull/77494) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Support SQLAlchemy 2.1 type hints |
| [#77359](https://github.com/apache/airflow/pull/77359) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Stop SQLAlchemy subquery warning when loading the latest serialized Dag (#73461) |
| [#77218](https://github.com/apache/airflow/pull/77218) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Drop ESLint from the UI now that oxlint runs every rule |
| [#77178](https://github.com/apache/airflow/pull/77178) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Replace the deprecated `airflow.utils.operator_helpers` import |
| [#77138](https://github.com/apache/airflow/pull/77138) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Potential secret or credential in diff (security.assigned-secret) | Enhance API JWT invalidation for FAB auth manager |
| [#77016](https://github.com/apache/airflow/pull/77016) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Syntax/parse error in changed source file | Bump lang SDK versions after the 1.0.0 release |
| [#76983](https://github.com/apache/airflow/pull/76983) | merged | `aiv:needs-fix` | Added test has no assertion | [v3-4-test] Take the Postgres migration lock without a bound parameter (#76976) |
| [#76976](https://github.com/apache/airflow/pull/76976) | merged | `aiv:needs-fix` | Added test has no assertion | Take the Postgres migration lock without a bound parameter |
| [#76967](https://github.com/apache/airflow/pull/76967) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Serialize mapped stub-task arguments and check mapped Dag shapes |
| [#76931](https://github.com/apache/airflow/pull/76931) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Migrate type linting from typescript-eslint to oxlint |
| [#76877](https://github.com/apache/airflow/pull/76877) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Let durable agent tasks use toolsets without an id |
| [#76874](https://github.com/apache/airflow/pull/76874) | closed_unmerged | `aiv:needs-fix` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | [chart/v1-2x-test] Add daily E2E flaky test report workflow with Slack notifications (#64446) |
| [#76859](https://github.com/apache/airflow/pull/76859) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Serialize JSON-safe user_defined_macros into SerializedDAG for triggerer availability |
| [#76857](https://github.com/apache/airflow/pull/76857) | merged | `aiv:needs-fix` | Added test has no assertion | Fix async S3Hook bucket resolution from service config |
| [#76793](https://github.com/apache/airflow/pull/76793) | merged | `aiv:needs-fix` | Added test has no assertion | Make durable flag reach default_args in PowerBIDatasetRefreshOperator |
| [#76747](https://github.com/apache/airflow/pull/76747) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Say in the AI Model tab which values are kept in external storage |
| [#76704](https://github.com/apache/airflow/pull/76704) | merged | `aiv:needs-fix` | Added test has no assertion | Use the BigQuery job's location in transfer operators |
| [#76662](https://github.com/apache/airflow/pull/76662) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Remove asset state store commands from airflowctl 0.1.x |
| [#76646](https://github.com/apache/airflow/pull/76646) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Fix Bedrock guardrail operators returning before guardrail is ready |
| [#76627](https://github.com/apache/airflow/pull/76627) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add static operator extra links rendered without XCom |
| [#76602](https://github.com/apache/airflow/pull/76602) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Mark Airflow 3.4.0 as the latest released version |
| [#76593](https://github.com/apache/airflow/pull/76593) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Check for pending provider candidates before starting a final release |
| [#76578](https://github.com/apache/airflow/pull/76578) | merged | `aiv:needs-fix` | Syntax/parse error in changed source file | [v3-4-test] Bump TypeScript SDK to 1.0.0 |
| [#76541](https://github.com/apache/airflow/pull/76541) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified; Added test has no assertion | Fix skill call counts and source links in the AI Model tab |
| [#76524](https://github.com/apache/airflow/pull/76524) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Upgrade important CI environment |
| [#76509](https://github.com/apache/airflow/pull/76509) | merged | `aiv:needs-fix` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Raise the FAB provider minimum to 3.10.2 for Dag permission sync |
| [#76491](https://github.com/apache/airflow/pull/76491) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Move most lint rules from ESLint to oxlint |
| [#76477](https://github.com/apache/airflow/pull/76477) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Tidy the ESLint config before the oxlint move |
| [#76472](https://github.com/apache/airflow/pull/76472) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Replace Prettier with oxfmt |
| [#76334](https://github.com/apache/airflow/pull/76334) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#76309](https://github.com/apache/airflow/pull/76309) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Show which skills an agent was offered and used in the AI Model tab |
| [#76301](https://github.com/apache/airflow/pull/76301) | merged | `aiv:needs-fix` | Syntax/parse error in changed source file | [v3-4-test] Bump TypeScript SDK to 1.0.0-beta2 (#76299) |
| [#76299](https://github.com/apache/airflow/pull/76299) | merged | `aiv:needs-fix` | Syntax/parse error in changed source file | Bump TypeScript SDK to 1.0.0-beta2 |
| [#76293](https://github.com/apache/airflow/pull/76293) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | [v3-4-test] Rename TypeScript SDK npm package to @apache-airflow/ts-sdk (#75959) |
| [#76122](https://github.com/apache/airflow/pull/76122) | merged | `aiv:needs-fix` | Added test has no assertion | [airflow-ctl/v0-1-test] Skip airflowctl state store tests on servers older than 3.3 (#75753) |
| [#76079](https://github.com/apache/airflow/pull/76079) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | [v3-4-test] Make asset state store entries scrollable (#75870) |
| [#76069](https://github.com/apache/airflow/pull/76069) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Bump the 3-4-core-ui-package-updates group across 1 directory with 34 updates |
| [#76065](https://github.com/apache/airflow/pull/76065) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Bump the 3-4-auth-ui-package-updates group across 1 directory with 8 updates |
| [#76063](https://github.com/apache/airflow/pull/76063) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Bump the 3-4-ui-plugin-template-package-updates group across 1 directory with 6 updates |
| [#76043](https://github.com/apache/airflow/pull/76043) | open | `aiv:needs-fix` | Added test has no assertion | Give a clear error at pytest startup when uv is too old |
| [#76024](https://github.com/apache/airflow/pull/76024) | merged | `aiv:needs-fix` | Added test has no assertion | Speed up Execution API asset-event responses |
| [#75959](https://github.com/apache/airflow/pull/75959) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Rename TypeScript SDK npm package to @apache-airflow/ts-sdk |
| [#75927](https://github.com/apache/airflow/pull/75927) | merged | `aiv:needs-fix` | Added test has no assertion | [airflow-ctl/v0-1-test] Parametrize airflowctl environment output tests (#75900) |
| [#75916](https://github.com/apache/airflow/pull/75916) | merged | `aiv:needs-fix` | Added test has no assertion | Stop ObjectStorage journal write failures from failing durable tasks |
| [#75900](https://github.com/apache/airflow/pull/75900) | merged | `aiv:needs-fix` | Added test has no assertion | Parametrize airflowctl environment output tests |
| [#75870](https://github.com/apache/airflow/pull/75870) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Make asset state store entries scrollable |
| [#75771](https://github.com/apache/airflow/pull/75771) | merged | `aiv:needs-fix` | Added test has no assertion | Stop importing airflow.utils.email in the SendGrid emailer |
| [#75753](https://github.com/apache/airflow/pull/75753) | merged | `aiv:needs-fix` | Added test has no assertion | Skip airflowctl state store tests on servers older than 3.3 |
| [#75719](https://github.com/apache/airflow/pull/75719) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Upgrade important CI environment |
| [#75711](https://github.com/apache/airflow/pull/75711) | merged | `aiv:needs-fix` | Added test has no assertion | Stop importing airflow.utils.email in the Amazon SES hook |
| [#75662](https://github.com/apache/airflow/pull/75662) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add mapped task feature to TaskGroup in the classic syntax |
| [#75518](https://github.com/apache/airflow/pull/75518) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Fix Common AI's AI Model tab for tasks inside a task loop |
| [#75503](https://github.com/apache/airflow/pull/75503) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Honor core cron settings across language SDKs |
| [#75482](https://github.com/apache/airflow/pull/75482) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | [v3-4-test] Add consolidated Language SDK compatibility matrix (#71757) |
| [#75313](https://github.com/apache/airflow/pull/75313) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Upgrade important CI environment |
| [#75311](https://github.com/apache/airflow/pull/75311) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-4-test] Add latest-package-managers flag to breeze ci upgrade and… |
| [#75300](https://github.com/apache/airflow/pull/75300) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Syntax/parse error in changed source file | [v3-4-test] TS SDK: Bump to 1.0.0-beta1 and align README with the guide (#74693) |
| [#75270](https://github.com/apache/airflow/pull/75270) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#75264](https://github.com/apache/airflow/pull/75264) | merged | `aiv:needs-fix` | Added test has no assertion | Treat in-progress Bedrock batch inference jobs as scheduled |
| [#75253](https://github.com/apache/airflow/pull/75253) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add Execution API endpoint for callback terminal state |
| [#75201](https://github.com/apache/airflow/pull/75201) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Require uv 0.13.1 |
| [#74946](https://github.com/apache/airflow/pull/74946) | merged | `aiv:needs-fix` | Added test has no assertion | Check hooks before cancelling BigQuery jobs in on_kill |
| [#74916](https://github.com/apache/airflow/pull/74916) | open | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Add `on_success_succeed_dagrun` option to teardown tasks |
| [#74902](https://github.com/apache/airflow/pull/74902) | merged | `aiv:needs-fix` | Added test has no assertion | Reject duplicate durable toolset ids and fail deferred tools with `UnsupportedToolDeferralError` |
| [#74845](https://github.com/apache/airflow/pull/74845) | open | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Add `on_success_succeed_dagrun` option to teardown tasks |
| [#74801](https://github.com/apache/airflow/pull/74801) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add mapped task feature to TaskGroup in the classic syntax |
| [#74693](https://github.com/apache/airflow/pull/74693) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Syntax/parse error in changed source file | TS SDK: Bump to 1.0.0-beta1 and align README with the guide |
| [#74641](https://github.com/apache/airflow/pull/74641) | merged | `aiv:needs-fix` | Added test has no assertion | Stop the secrets backend lookup from importing the task runner outside tasks |
| [#74619](https://github.com/apache/airflow/pull/74619) | open | `aiv:needs-fix` | Added test has no assertion | Make Kubernetes pod-wait timeouts immune to system clock changes |
| [#74577](https://github.com/apache/airflow/pull/74577) | open | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Avoid forking OpenLineage process executor in API server |
| [#74447](https://github.com/apache/airflow/pull/74447) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Rename `HookToolset` `tool_name_prefix` to `tool_prefix` |
| [#74446](https://github.com/apache/airflow/pull/74446) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Stop one failed executor callback from crashing the scheduler |
| [#74415](https://github.com/apache/airflow/pull/74415) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Sync the TS SDK supervisor schema from its Task SDK source |
| [#74367](https://github.com/apache/airflow/pull/74367) | merged | `aiv:needs-fix` | Added test has no assertion | UI: Move UI-only e2e checks to unit tests |
| [#74201](https://github.com/apache/airflow/pull/74201) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add native async execution to AgentOperator and @task.agent |
| [#74165](https://github.com/apache/airflow/pull/74165) | open | `aiv:needs-fix` | Added test has no assertion | Stop writing Dag processor log files when the log target is stdout |
| [#74149](https://github.com/apache/airflow/pull/74149) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Potential secret or credential in diff (security.assigned-secret) | Add async aget_conn and acreate_embeddings to OpenAIHook |
| [#74139](https://github.com/apache/airflow/pull/74139) | open | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified; Added test has no assertion | Drop the Dag inventory from Lang-SDK bundle metadata |
| [#74125](https://github.com/apache/airflow/pull/74125) | merged | `aiv:needs-fix` | Added test has no assertion | Add a document_classifier_deletable waiter with unit tests |
| [#74050](https://github.com/apache/airflow/pull/74050) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Allow nested transactions in CommitProhibitorGuard. |
| [#73909](https://github.com/apache/airflow/pull/73909) | open | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add param presets to pre-fill the trigger form |
| [#73882](https://github.com/apache/airflow/pull/73882) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-3-test] Upgrade important CI environment |
| [#73866](https://github.com/apache/airflow/pull/73866) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | [v3-3-test] Recognize grouped PR references in provider changelog tooling (#73855) |
| [#73855](https://github.com/apache/airflow/pull/73855) | merged | `aiv:needs-fix` | Added test has no assertion | Recognize grouped PR references in provider changelog tooling |
| [#73847](https://github.com/apache/airflow/pull/73847) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Cover native TypeScript and Java Dags, including control flow, in the e2e suites |
| [#73822](https://github.com/apache/airflow/pull/73822) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#73723](https://github.com/apache/airflow/pull/73723) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | TS SDK: embed one source region per native Dag file |
| [#73695](https://github.com/apache/airflow/pull/73695) | merged | `aiv:needs-fix` | Potential secret or credential in diff (security.assigned-secret) | Stop Keycloak middleware from reissuing a JWT revoked during the request |
| [#73683](https://github.com/apache/airflow/pull/73683) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | AIP-104: Task Spreading |
| [#73668](https://github.com/apache/airflow/pull/73668) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-3-test] Raise curated dependency floors in ci upgrade runs (#73657) |
| [#73657](https://github.com/apache/airflow/pull/73657) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Raise curated dependency floors in ci upgrade runs |
| [#73621](https://github.com/apache/airflow/pull/73621) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Revert "[main] Upgrade important CI environment" |
| [#73510](https://github.com/apache/airflow/pull/73510) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Ignore stale executor success with per-invocation workload_run_id |
| [#73504](https://github.com/apache/airflow/pull/73504) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Make Pub/Sub return_immediately configurable, deprecate its default |
| [#73503](https://github.com/apache/airflow/pull/73503) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Use os.posix_spawn instead of fork+exec in the task-sdk supervisor |
| [#73501](https://github.com/apache/airflow/pull/73501) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add ClassifierRetryPolicy and keep LLMRetryPolicy as the text-model policy it was |
| [#73500](https://github.com/apache/airflow/pull/73500) | merged | `aiv:needs-fix` | Added test has no assertion | Stop running duplicate virtualenv operator tests |
| [#73488](https://github.com/apache/airflow/pull/73488) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Bump the eslint group across 1 directory with 5 updates |
| [#73461](https://github.com/apache/airflow/pull/73461) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Stop SQLAlchemy subquery warning when loading the latest serialized Dag |
| [#73450](https://github.com/apache/airflow/pull/73450) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Let `LLMRetryPolicy` run on a classifier model with author-defined categories |
| [#73279](https://github.com/apache/airflow/pull/73279) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Airflow 3.3.2 has been released |
| [#73233](https://github.com/apache/airflow/pull/73233) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#73188](https://github.com/apache/airflow/pull/73188) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | TS SDK: register mixed-language task handlers with the TaskHandler class |
| [#73187](https://github.com/apache/airflow/pull/73187) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | TS SDK: replace DagRegistry with Bundle, and serveDags with bundle.serve |
| [#73122](https://github.com/apache/airflow/pull/73122) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | TS SDK: replace TaskHandlerArgs with getContext and getClient |
| [#73114](https://github.com/apache/airflow/pull/73114) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#73046](https://github.com/apache/airflow/pull/73046) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Restore static checks on v3-3-test |
| [#73042](https://github.com/apache/airflow/pull/73042) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-3-test] Upgrade important CI environment |
| [#72983](https://github.com/apache/airflow/pull/72983) | closed_unmerged | `aiv:needs-fix` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Backport 3817ee6 chart/v1 2x test |
| [#72860](https://github.com/apache/airflow/pull/72860) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Keep date-only range ends inclusive |
| [#72857](https://github.com/apache/airflow/pull/72857) | merged | `aiv:needs-fix` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Consolidate Celery default configuration tests |
| [#72764](https://github.com/apache/airflow/pull/72764) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add remaining filters to the Assets search page |
| [#72752](https://github.com/apache/airflow/pull/72752) | open | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Deprecate legacy remote logging branches in airflow_local_settings |
| [#72576](https://github.com/apache/airflow/pull/72576) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Fix crash when a metrics timer is stopped before it is started |
| [#72542](https://github.com/apache/airflow/pull/72542) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Add EKS operator for commands in existing Pods |
| [#72495](https://github.com/apache/airflow/pull/72495) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Add machine-readable RBAC reference to BaseAuthManager |
| [#72314](https://github.com/apache/airflow/pull/72314) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#72262](https://github.com/apache/airflow/pull/72262) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add OIDC worker token verification to Edge3 |
| [#72181](https://github.com/apache/airflow/pull/72181) | merged | `aiv:needs-fix` | Added test has no assertion | Indent the Dag code fixtures in the version inflation checker tests |
| [#72131](https://github.com/apache/airflow/pull/72131) | merged | `aiv:needs-fix` | Added test has no assertion | Implement async state store methods for object storage backend |
| [#72086](https://github.com/apache/airflow/pull/72086) | closed_unmerged | `aiv:needs-fix` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Move default Celery tests to dedicated module |
| [#72039](https://github.com/apache/airflow/pull/72039) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add reparse support for DAG import errors |
| [#72028](https://github.com/apache/airflow/pull/72028) | merged | `aiv:needs-fix` | Added test has no assertion | Clean up comments and tests for the Dag version inflation checker |
| [#72022](https://github.com/apache/airflow/pull/72022) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Enable the airflow.utils.timezone ban rule |
| [#72000](https://github.com/apache/airflow/pull/72000) | merged | `aiv:needs-fix` | Added test has no assertion | Allow keeping PostgresHook SQLAlchemy engines on psycopg2 |
| [#71939](https://github.com/apache/airflow/pull/71939) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Fix Spark standalone driver status polling to use the REST API port |
| [#71843](https://github.com/apache/airflow/pull/71843) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Publish TypeScript SDK with trusted credentials |
| [#71833](https://github.com/apache/airflow/pull/71833) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Improve TypeScript SDK API reference navigation |
| [#71811](https://github.com/apache/airflow/pull/71811) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Fix dag processor crash when a killed parsing subprocess still has buffered logs |
| [#71757](https://github.com/apache/airflow/pull/71757) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Add consolidated Language SDK compatibility matrix |
| [#71732](https://github.com/apache/airflow/pull/71732) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Fix airflow db clean failing when a dag filter is used |
| [#71693](https://github.com/apache/airflow/pull/71693) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Document the API pagination limit in OpenAPI |
| [#71652](https://github.com/apache/airflow/pull/71652) | merged | `aiv:needs-fix` | Added test has no assertion | Add deferrable mode to EmrServerlessJobSensor |
| [#71627](https://github.com/apache/airflow/pull/71627) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Fix datetime pickers unusable on Firefox and Safari |
| [#71592](https://github.com/apache/airflow/pull/71592) | merged | `aiv:needs-fix` | Added test has no assertion | Explicitly convert map_index to str |
| [#71590](https://github.com/apache/airflow/pull/71590) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#71563](https://github.com/apache/airflow/pull/71563) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | UI: Stop using React.FC and the React type namespace |
| [#71492](https://github.com/apache/airflow/pull/71492) | merged | `aiv:needs-fix` | Added test has no assertion | Make KPO durable execution inert below Airflow 3.3 |
| [#71486](https://github.com/apache/airflow/pull/71486) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Airflow 3.3.1 has been released |
| [#71478](https://github.com/apache/airflow/pull/71478) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Find providers in the registry by the external services they reach |
| [#71427](https://github.com/apache/airflow/pull/71427) | merged | `aiv:needs-fix` | Added test has no assertion | Deprecate Dataproc ClusterGenerator helper class |
| [#71345](https://github.com/apache/airflow/pull/71345) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Fix execution_timeout not interrupting a hung virtualenv subprocess |
| [#71323](https://github.com/apache/airflow/pull/71323) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Restore DagBag include_examples as a deprecated no-op argument |
| [#71214](https://github.com/apache/airflow/pull/71214) | open | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Store executor callback DagRun references in the database |
| [#71211](https://github.com/apache/airflow/pull/71211) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Replace `resume_glue_job_on_retry` with durable execution for `GlueJobOperator` |
| [#71064](https://github.com/apache/airflow/pull/71064) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add opt-in append_blob write mode for WASB task logs |
| [#70981](https://github.com/apache/airflow/pull/70981) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Potential secret or credential in diff (security.assigned-secret) | Disable separate Keycloak JWTs for Airflow v3.2- |
| [#70956](https://github.com/apache/airflow/pull/70956) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Potential secret or credential in diff (security.aws-key); Potential secret or credential in diff (security.slack-token) | Redact well-known secret formats in logs and rendered fields |
| [#70911](https://github.com/apache/airflow/pull/70911) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Consolidate Dag list search and filters |
| [#70890](https://github.com/apache/airflow/pull/70890) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Added test has no assertion | Mask nested entities when writing bulk audit-log entries |
| [#70777](https://github.com/apache/airflow/pull/70777) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Upgrade UI dependencies (major bumps) |
| [#70690](https://github.com/apache/airflow/pull/70690) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Fix CeleryExecutor fork deadlock that hangs the scheduler |
| [#70640](https://github.com/apache/airflow/pull/70640) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Enable ruff B023 (function-uses-loop-variable) and fix violations |
| [#70636](https://github.com/apache/airflow/pull/70636) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Wait for Job pods before failing KubernetesJobOperator discovery |
| [#70569](https://github.com/apache/airflow/pull/70569) | merged | `aiv:needs-fix` | Added test has no assertion | Add `DmsReloadTablesOperator` |
| [#70550](https://github.com/apache/airflow/pull/70550) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Potential secret or credential in diff (security.assigned-secret) | Move keycloak JWT tokens to separate cookies |
| [#70546](https://github.com/apache/airflow/pull/70546) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file | Upgrade UI dependencies (patch/minor and dev-tooling bumps) |
| [#70498](https://github.com/apache/airflow/pull/70498) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | Match providers to Explore categories by integration name, not just id |
| [#70475](https://github.com/apache/airflow/pull/70475) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Add callback support on kubernetes executors |
| [#70347](https://github.com/apache/airflow/pull/70347) | merged | `aiv:needs-fix` | Added test has no assertion | Fix PsrpOperator option checks |
| [#70234](https://github.com/apache/airflow/pull/70234) | merged | `aiv:needs-fix` | Added test has no assertion | Fix KubernetesPodOperator dry_run requiring live Kubernetes API client |
| [#70228](https://github.com/apache/airflow/pull/70228) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Parse additional Kafka, Redis & SQS options in `broker_transport_options` |
| [#70188](https://github.com/apache/airflow/pull/70188) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Go SDK: fix data race on Edge Worker's activeWorkloads map |
| [#69999](https://github.com/apache/airflow/pull/69999) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#69990](https://github.com/apache/airflow/pull/69990) | merged | `aiv:needs-fix` | Added test has no assertion | Allow Common AI SQL imports without DataFusion |
| [#69799](https://github.com/apache/airflow/pull/69799) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Add deferrable mode to DynamoDBValueSensor |
| [#69757](https://github.com/apache/airflow/pull/69757) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Support TaskFlow call syntax on stub tasks for the Lang SDK |
| [#69480](https://github.com/apache/airflow/pull/69480) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Airflow 3.3.0 has been released |
| [#69445](https://github.com/apache/airflow/pull/69445) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#69368](https://github.com/apache/airflow/pull/69368) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Syntax/parse error in changed source file | fix(fab): decode session serializer bytes to string for cookie-based sessions (fixes #64921) |
| [#69270](https://github.com/apache/airflow/pull/69270) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Added test has no assertion | Fix custom stats metrics not being sent from plugins/listeners |
| [#69198](https://github.com/apache/airflow/pull/69198) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#69136](https://github.com/apache/airflow/pull/69136) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Merge marker, SEARCH/REPLACE paste, elision, or placeholder (invariant.placeholder) | Add LDAP Authentication Support to Teradata Provider |
| [#69085](https://github.com/apache/airflow/pull/69085) | merged | `aiv:needs-fix`, `aiv:needs-intent` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Upgrade the Airflow version to 3.4.0 and Task SDK version to 1.4.0 |
| [#69079](https://github.com/apache/airflow/pull/69079) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Syntax/parse error in changed source file; syntax.unverified | Add TypeScript coordinator runtime |
| [#68952](https://github.com/apache/airflow/pull/68952) | closed_unmerged | `aiv:needs-fix` | Added test has no assertion | Let deferrable tasks reconnect without polling |
| [#68933](https://github.com/apache/airflow/pull/68933) | merged | `aiv:needs-fix`, `aiv:needs-intent`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [main] Upgrade important CI environment |
| [#68894](https://github.com/apache/airflow/pull/68894) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | [v3-3-test] Create test case to verify mapped task as result (#68550) |
| [#68888](https://github.com/apache/airflow/pull/68888) | merged | `aiv:needs-fix`, `aiv:needs-tests` | Added test has no assertion | Add shared_stream_cohort_grace_period to reduce missed events on triggerer restart |
| [#68855](https://github.com/apache/airflow/pull/68855) | closed_unmerged | `aiv:needs-fix` | Syntax/parse error in changed source file | Fix in-process Execution API loop stopped while its transport is in use |
| [#68817](https://github.com/apache/airflow/pull/68817) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Bump the 3-3-core-ui-package-updates group across 1 directory with 44 updates |
| [#68809](https://github.com/apache/airflow/pull/68809) | closed_unmerged | `aiv:needs-fix`, `aiv:needs-tests` | Unresolved/hallucinated import not in manifest (dependency.unresolved-python-import) | Bump the 3-3-auth-ui-package-updates group across 1 directory with 16 updates |
| [#68795](https://github.com/apache/airflow/pull/68795) | merged | `aiv:needs-fix` | Added test has no assertion | Fix nested non-Dag with-statement exiting the Dag context in version inflation checker |

## Why Some PRs Were Not Scored

| Reason | Meaning | PRs |
|---|---|---:|
| `missing_base_files` | A changed file was missing at the recorded base commit, so the base could not be rebuilt | 652 |
| `file_over_2mib` | A changed file is larger than the 2 MiB that aiv-cli reads per file (for example a regenerated uv.lock). aiv-cli stops with exit code 3 instead of skipping the file | 271 |
| `patch_apply_empty` | GitHub patch did not apply to the stored base files (the PR changes nothing the harness can rebuild) | 241 |
| `timeout` | The run exceeded the harness limit of 120 seconds per PR on a shared machine | 63 |
| `no_text_patch` | GitHub returned no text patch (binary files or a diff too large for the API) | 22 |
| `relative_import_crash` | aiv-cli stopped with exit code 2: the dependency gate crashed on a relative Python import such as `from .. import Self` (fix in https://github.com/vaquarkhan/aiv-integrity-gate/pull/30) | 2 |

## Readiness After the 3.0.2 Calibration (Replayed)

| Label | Human, as reported | Human, 3.0.2 defaults | Human, 3.0.2 in a full checkout | Human, full checkout + allow_area_prefixes | Bot, as reported | Bot, 3.0.2 defaults |
|---|---:|---:|---:|---:|---:|---:|
| aiv:review-ready | 3,672 (52.1%) | 3,768 (53.5%) | 4,426 (62.8%) | 4,430 (62.9%) | 802 (74.5%) | 823 (76.4%) |
| aiv:needs-intent | 1,625 (23.1%) | 1,625 (23.1%) | 1,625 (23.1%) | 1,621 (23.0%) | 126 (11.7%) | 126 (11.7%) |
| aiv:needs-tests | 2,792 (39.6%) | 2,667 (37.8%) | 1,722 (24.4%) | 1,722 (24.4%) | 220 (20.4%) | 195 (18.1%) |
| aiv:needs-fix | 197 (2.8%) | 197 (2.8%) | 197 (2.8%) | 197 (2.8%) | 41 (3.8%) | 41 (3.8%) |
