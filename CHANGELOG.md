# Changelog

All notable changes to **AIV Integrity Gate** are documented here. Version numbers follow the Maven reactor (`aiv-gate` parent POM).

## Unreleased

### User-facing

- **Skip label with a receipt:** `skip-label` (Action input, CLI `--skip-label`; still off by default) no longer exits before AIV runs. The CLI skips only when the pull request carries the exact label and the GitHub API shows that the account that applied it has the `triage`, `write`, `maintain` or `admin` role; any other case, including a malformed event file or an API error, runs every gate and adds a `[SKIP-LABEL-REFUSED]` notice. A skip writes a receipt: the JSON report gains `"skipped": true` and a `skip` object (`verdict`, `reason`, `label`, `pull_request`, `head_sha`, `actor`, `actor_role`, `event`, `event_action`, `timestamp`) and reports `passed: false` and `fully_checked: false` because no gate ran, while the process exits 0; SARIF carries it under `runs[].properties.skipped` / `skip`; `--audit-log` appends it to the hash chain. The GitHub check concludes `neutral`, and the findings labels and comment are removed. The fields are additive, so `schema_version` stays `3`; consumers should check `skipped` before reading `passed`. `aiv init --workflow` now lists `labeled` and `unlabeled` in the `pull_request` types. See `docs/GITHUB-QUICKSTART.md#skip-label-off-by-default`.
- **JEV workflow proves a JEV call:** `jev-bedrock-review.yml` runs a dedicated protected policy (`.github/aiv-jev/config.yaml`, only `jev` enabled, `severity: warn`) and fails unless the adapter's `/stats` call count rose by exactly one and the receipt shows a JEV answer.

- **Reproducible release JARs ([#76](https://github.com/vaquarkhan/aiv-integrity-gate/issues/76)):** the build sets `project.build.outputTimestamp`, so the GitHub Release and Maven Central builds of a tag produce identical bytes. The 3.0.4 JARs on the two channels differ; `docs/DEPLOYMENT.md` lists both checksums.
- **Action checksum by default ([#76](https://github.com/vaquarkhan/aiv-integrity-gate/issues/76)):** with `aiv-version` 3.0.5 or later and no `cli-jar-sha256`, the Action verifies the Maven Central JAR against the `.sha256` published on the GitHub release (new input `release-checksum-base`) and stops on a mismatch or a missing checksum. Earlier versions keep the existing warning. An explicit `cli-jar-sha256` still takes precedence.

- **Findings comment ([#75](https://github.com/vaquarkhan/aiv-integrity-gate/issues/75)):** `comment-deterministic-findings` now updates AIV's existing comment instead of posting a new one on every run, and removes it when the findings clear. Earlier releases could not read the comment id from real GitHub responses. The publisher now reads every page of comments and deletes duplicate AIV comments left by earlier runs. A malformed comments response fails the publish step instead of posting another comment.

- **Safe `aiv init` ([#56](https://github.com/vaquarkhan/aiv-integrity-gate/issues/56), [#77](https://github.com/vaquarkhan/aiv-integrity-gate/issues/77), [#84](https://github.com/vaquarkhan/aiv-integrity-gate/issues/84)):** the config written by `init` without a preset now marks `test-adequacy` and `design` as `severity: warn`, matching zero-config and the 3.0.4 presets; 3.0.4 wrote them as blocking. `init --workflow` writes a workflow in `mode: shadow` (one findings comment and the advisory label, never a failed build on findings) instead of enabling every label and comment writer; its header explains how to switch to `mode: gate`. `init` now rejects unknown options, missing values, a repeated `--workspace` or `--preset`, and unknown presets with exit code 2 before writing anything; earlier releases ignored typos such as `--presett` and wrote the default config.

- **Readiness gaps ([#80](https://github.com/vaquarkhan/aiv-integrity-gate/issues/80)):** `aiv triage readiness` labels a report with no findings but `fully_checked: false` as `aiv:review-ready-with-gaps` instead of `aiv:review-ready`, and copies `fully_checked` and `not_checked` into the readiness JSON. Fully checked reports are labelled as before.
- **Triage check and queue counts ([#79](https://github.com/vaquarkhan/aiv-integrity-gate/issues/79)):** `aiv triage snapshot` does not read branch protection, so it now writes `checks.observed_failed` / `observed_pending` instead of `required_failed` / `required_missing`. Replay accepts both forms (existing snapshots still load), and a draft proposal based on observed counts says that optional checks count too. A zero count is omitted when the head commit has a full page of check runs. Per-author `open_prs` / `failing_open_prs` are written only when the capture holds every open PR; a capture cut off at `--limit` omits them, so the per-author rules are skipped instead of firing on a subset.

- **Pre-commit ([#78](https://github.com/vaquarkhan/aiv-integrity-gate/issues/78)):** the hook wrappers now check the first commit of a new repository against an empty tree instead of failing on the missing `HEAD`. `docs/PRE-COMMIT.md` no longer recommends `pre-commit run aiv-gate --all-files`, which checked only the staged index and passed with nothing staged; it documents `AIV_DIFF_BASE` / `AIV_DIFF_HEAD` for whole-branch runs.
- **Security policy ([#81](https://github.com/vaquarkhan/aiv-integrity-gate/issues/81)):** `SECURITY.md` lists 3.x as the supported line (it still said 2.x), states response targets, and adds an end-of-life rule for older major lines.
- **GitHub Checks annotations ([#83](https://github.com/vaquarkhan/aiv-integrity-gate/issues/83)):** when a run has more than 50 findings (GitHub's limit per request), the check summary now says "Showing 50 of N annotations" and points to the JSON report instead of dropping the rest silently. Annotations use the finding's end line when it has one; they previously always ended on the start line.
- **Verified JAR downloads ([#60](https://github.com/vaquarkhan/aiv-integrity-gate/issues/60)):** `scripts/aiv-pre-commit.sh` and `.ps1` check a downloaded JAR against `AIV_CLI_JAR_SHA256`, or the `.sha256` Maven Central publishes when it is unset, and cache it only on a match. With `AIV_CLI_JAR_SHA256` set, a cached JAR is checked on every run. `aiv init --workflow` adds a commented `cli-jar-sha256` line with the URL of the release checksum. Action examples pin `cli-jar-sha256`, and the CI snippets and demo READMEs run `sha256sum -c` after `curl`. `scripts/validate-release-contract.py` fails when a documented digest differs from the one in `docs/DEPLOYMENT.md`.
- **JEV Bedrock workflow ([#61](https://github.com/vaquarkhan/aiv-integrity-gate/issues/61)):** `jev-bedrock-review.yml` checks the downloaded JAR with `sha256sum -c` against `AIV_CLI_SHA256`, or against `<AIV_CLI_URL>.sha256` when that variable is unset, and stops if neither matches, and installs the adapter dependency before AWS credentials are configured. The adapter returns and logs an ARN model id as its resource name plus `(ARN redacted)`, in `/stats`, in the answer response (which AIV copies into the receipt) and in the startup line. The Terraform output and prod README now name the role variable `JEV_BEDROCK_ROLE_ARN`, as the workflow reads it. The adapter README says `JEV_BEDROCK_ENABLED` must be a repository or organization variable, because the job-level `if` cannot read environment variables.

### Docs

- **Zero-config defaults ([#55](https://github.com/vaquarkhan/aiv-integrity-gate/issues/55)):** the pages, gate tables and diagrams now say that with no config file ten gates run, five blocking (including `security`) and five advisory. `docs/DEVELOPER-CONFIGURATION.md#default-gates` explains once how this differs from a config file that omits a gate. The `index.html` claim that `design` blocks by default is corrected.
- **Severity placement ([#57](https://github.com/vaquarkhan/aiv-integrity-gate/issues/57)):** gate examples put `severity` beside `id` instead of inside `config`, say which `test-adequacy` findings can block, and use `severity: fail` instead of `block`.
- **Dependency exceptions ([#58](https://github.com/vaquarkhan/aiv-integrity-gate/issues/58)):** dependency docs use `whitelist`, the key the gate reads, instead of `allow`, explain the matching rule, and drop the unread `file_extensions` option.
- **Demo workflows ([#59](https://github.com/vaquarkhan/aiv-integrity-gate/issues/59)):** the Airflow and Iceberg demo workflows pass `GITHUB_TOKEN` to the AIV step so `--label-review-tier` works.
- **Current JAR in instructions ([#62](https://github.com/vaquarkhan/aiv-integrity-gate/issues/62)):** script defaults that named `aiv-cli-1.0.4.jar` or `aiv-cli-3.0.1.jar` (`scripts/e2e-*.py`, the Iceberg 1-year scorer, bench-lab, the selected-real Airflow runner and the benchmark site generator) now derive the JAR name from the root `pom.xml` version. Instructions in the AI review handoff, benchmark READMEs, usage strings and the proposal pilot name `aiv-cli-3.0.4.jar`. Lines that record which JAR produced a past result are unchanged, and the Airflow verification page says its receipts are historical.
- **Qualified claims ([#65](https://github.com/vaquarkhan/aiv-integrity-gate/issues/65)):** the README says which gates may use the network (`package-existence`, `jev`, `external`) and that determinism holds for pinned local inputs. It also limits the secret check to known patterns on added lines, names the languages that are parsed in process or need a toolchain, and says that the audit trail is tamper-evident only with an externally anchored head. The compare page and the Magpie guide no longer say "no network in gate evaluation", and a research note no longer says "tamper-proof".
- **`aiv explain` texts ([#88](https://github.com/vaquarkhan/aiv-integrity-gate/issues/88)):**
  - `density` is described as a heuristic aid, and lists its rules and which presets enable it.
  - `invariant` says its checks run on added lines (the whole file only when no line diff exists), lists the current rules, and gives the real preset posture.
  - `syntax` says JSON uses `JsonLite`, and that a missing toolchain is reported as `syntax.unverified` rather than passed.
- **AI-DLC sensors ([#86](https://github.com/vaquarkhan/aiv-integrity-gate/issues/86)):** both packaged sensors are labelled as file-local evidence (`--file`), with `--request` named as the authoritative phase gate. `integrations/aidlc/aiv_aidlc_sensor.py` is the single source, and `plugin/tools/aiv-aidlc-sensor.py` is a byte-identical copy that a new test keeps in sync. The source uses `from __future__ import annotations`, so its type hints also run on Python before 3.10. The README and `integrations/aidlc/README.md` link to an AI-DLC section that exists (part of [#90](https://github.com/vaquarkhan/aiv-integrity-gate/issues/90)).
- **Docs consistency ([#87](https://github.com/vaquarkhan/aiv-integrity-gate/issues/87), [#89](https://github.com/vaquarkhan/aiv-integrity-gate/issues/89), [#90](https://github.com/vaquarkhan/aiv-integrity-gate/issues/90)):**
  - OPA is described as one consumer of the JSON report, not a shipped front door.
  - The adversarial product review is labelled as a historical record (2026-11-08, `c3409a4d`, release 2.0).
  - Release 2.0 is no longer called current.
  - The presets table lists `design` and `test-adequacy` as advisory in `java-ci` and `agent-paste-strict`.
  - Triage status matches the shipped commands.
  - The Copilot pipeline page says which outputs this repository's `aiv.yml` writes.
  - `evidence_digest` is described as covering the request and the canonical policy.
  - The example project says its workflow downloads the JAR.
- **E2E CLI regression suite in CI ([#24](https://github.com/vaquarkhan/aiv-integrity-gate/issues/24)):** added `scripts/e2e-cli-regression.py` and a dedicated `CLI e2e regression` job in `.github/workflows/aiv.yml` that runs the packaged `aiv-cli` JAR against five temporary Git fixture repositories (four historical false-positive regressions plus one hard-block control).
- **Proof-page generator accessibility and mobile layout (part of [#66](https://github.com/vaquarkhan/aiv-integrity-gate/issues/66)):** `benchmarks/iceberg-1yr/make_report.py` now emits a viewport meta tag, responsive grid and `@media` rules, `.table-wrap` overflow wrappers, `role="tablist"`/`tab`/`tabpanel` with `aria-selected`, `aria-controls`, and arrow-key navigation, `aria-label` on all filter controls, `aria-label` + `<title>` on all chart SVGs, breadcrumb links back to AIV Home and Benchmarks, and `<h2>` headings on the Graphs and list panels. Published proof pages will be regenerated once the current Airflow and Iceberg reruns finish.
- **JPEG-encoded images ([#73](https://github.com/vaquarkhan/aiv-integrity-gate/issues/73)):** renamed the six JPEG-encoded files under `docs/images/` (`aiv-demo-fail`, `aiv-demo-pass`, `aiv-hero-banner`, `aiv-hex-architecture`, `aiv-shift-left`, `aiv-value-flow`) from `.png` to `.jpg` and updated all references. `scripts/validate-docs.py` now checks that every `.png` in `docs/images/` starts with the PNG signature.
- **Review-queue funnel label ([#72](https://github.com/vaquarkhan/aiv-integrity-gate/issues/72)):** `docs/images/aiv-review-queue.png` and its figcaption in `docs/index.html` now label the funnel numbers as illustrative, not measured, and the subtitle matches the caption (AIV labels and ranks changes and does not close PRs or remove them from the human pile by itself).
- **Merge authority captions ([#68](https://github.com/vaquarkhan/aiv-integrity-gate/issues/68)):** captions next to `aiv-pr-to-reviewer.png`, `aiv-value-flow.png`, and `aiv-shift-left.png` across `docs/index.html`, `docs/START.md`, `docs/gates/index.html`, and `docs/PRE-COMMIT.md` now state that a hard finding fails the AIV check and blocks merge only when branch protection or a ruleset requires that check.
- **Gate catalog consistency ([#70](https://github.com/vaquarkhan/aiv-integrity-gate/issues/70)):** `docs/images/aiv-gate-catalog.svg` is now the single published 23-gate catalog across all pages, with `package-existence` and `security` matching zero-config defaults in both `aiv-gate-catalog.svg` and `fig-pipeline-flow.svg`. The duplicate `aiv-23-gates.png` embed on `docs/index.html` is replaced by `aiv-gate-catalog.svg`, and the unused 16-gate `docs/images/aiv-gate-catalog.png` is deleted.
- **Slide correction notes ([#71](https://github.com/vaquarkhan/aiv-integrity-gate/issues/71)):** all 18 "GATE n OF 18" slides on `docs/slides/index.html` now carry a `slide-now` note pointing to release 3.0.4 and the 23-gate addendum, matching the other 8 stale slides. `scripts/validate-docs.py` checks this.
- **Trust boundary figure and `AIVConfig` Javadoc ([#69](https://github.com/vaquarkhan/aiv-integrity-gate/issues/69)):** `docs/images/fig-trust-boundary.png` now states that `/aiv skip` is never honored and every attempt emits `[SKIP-IGNORED]`, matching `Orchestrator.java`. `AIVConfig.getSkipAllowlist()` Javadoc notes that `skip_allowlist` is retained for compatibility only and has no effect.
- **Accessibility ([#67](https://github.com/vaquarkhan/aiv-integrity-gate/issues/67), [#74](https://github.com/vaquarkhan/aiv-integrity-gate/issues/74)):** each slide thumbnail link on `docs/slides/index.html` has an `aria-label` of the form "Slide N: title", and the muted text in `docs/images/fig-pipeline-flow.svg` is `#475467`, at least 6.8:1 on every background in the figure. `scripts/validate-docs.py` checks both.
- **Output paths ([#85](https://github.com/vaquarkhan/aiv-integrity-gate/issues/85)):** the CLI reference states that `--output-json`, `--output-sarif` and `--output-fix-brief` resolve against the current directory while `--diff-json`, `--baseline` and `--audit-log` resolve against `--workspace`. Behavior is unchanged.

### Maintainer-facing

- **Release runbook ([#91](https://github.com/vaquarkhan/aiv-integrity-gate/issues/91)):** [docs/RELEASING.md](docs/RELEASING.md) gives a second maintainer the commands, required access and failure recovery for the version bump, validation, tag, GitHub release, GHCR image, Maven Central, docs pins and Marketplace. It also documents the rollback, internal mirror, source build and fork path for adopters. The release checklist no longer refers to a floating major tag that is not published. `scripts/validate-release-contract.py` fails if the runbook stops naming a release workflow, a Maven Central secret or the version sync script.
- **Python suites in CI ([#82](https://github.com/vaquarkhan/aiv-integrity-gate/issues/82)):** a new `Python suites` job in `aiv.yml` runs the appendix, review-ledger, JEV Bedrock adapter, AI-DLC sensor and external-checkout integration tests (the last skips itself without its root variable) and `scripts/validate-docs.py`. Appendix freshness is reported as a warning so a change to an embedded source file does not fail CI.
- **AI review source appendix ([#64](https://github.com/vaquarkhan/aiv-integrity-gate/issues/64)):** the generator no longer hard-codes the last default-off gate, three stale anchors are updated, and the appendix is regenerated. `--check` and its tests pass.
- **`validate-docs.py`:** fenced code blocks close only on their own fence, so a four-backtick block that contains a three-backtick line no longer leaks code into the link check.

## 3.0.4

### User-facing

- **Blocking policy (defaults & presets):** `test-adequacy` and `design` are now advisory (`severity: warn`) by default in zero-config runs and in the `agent-paste-strict` and `java-ci` presets. Only objective, near-zero-FP gates (`syntax`, `invariant`, `dependency`, `package-existence`, `security`) block by default.
- **`test-adequacy`:** `assertion-free-test` now recognizes explicit "does-not-raise" test idioms (`does_not_raise`, `doesNotThrow`, `# must not raise` / `must not throw`, `no exception`, and waiter `.wait(` calls).
- **Not-checked reporting ([#40](https://github.com/vaquarkhan/aiv-integrity-gate/issues/40)):** a pass no longer hides what AIV could not verify. Files a gate reports as unverified (rule ids ending `.unverified`, for example TypeScript that `node --experimental-strip-types` cannot check, or a package whose registry was unreachable) and checks a gate skipped (`SKIPPED ...` notes such as a missing external tool or an unset `jev` key, and change-policy facts that were unavailable) are listed in every output:
  - `--output-json`: new top-level `fully_checked` (boolean) and `not_checked` (array of `gate`, `rule_id`, `file` or `null`, `reason`). Additive; `schema_version` stays `3`.
  - `--output-sarif`: run properties `fullyChecked`, `notCheckedCount` and `notCheckedSummary`.
  - Terminal report: a `Not checked:` line under the unchanged `Overall:` line, with up to 20 items.
  - `--publish-github-checks`: the title reads, for example, `AIV passed; 2 files unverified (syntax)`, and the summary lists the items first.
  - `--output-fix-brief`: a final "Not checked" section.
- **Deterministic findings comment ([#41](https://github.com/vaquarkhan/aiv-integrity-gate/issues/41)):** the comment now opens with a short summary (blocked or not blocked, hard and advisory counts per gate, what was not checked, the next step) and puts the findings table inside a collapsed `<details>` block. The comment is still created, updated in place and deleted as before, and still says it does not determine AI authorship.

False positives found by re-running every blocked Apache Airflow PR:

- **`syntax`:** JavaScript and TypeScript files that use `import`/`export` are checked as ES modules. Before this, every ES module file failed with `Cannot use import statement outside a module`. The reported message is now the `SyntaxError` line instead of the `Node.js v…` banner. TypeScript and JSX files that `node --experimental-strip-types` cannot verify are reported as unverified instead of hard parse failures (plain JS still fails). JSON files with comments or trailing commas (`devcontainer.json`, tool configs) are reported as unverified instead of broken.
- **`dependency`:** in a modified file only added import lines are checked, and only lines that are import statements (not prose such as "import the file" in a docstring). Lines inside a triple-quoted string (docstrings, Dag file fixtures) are skipped. Python imports are checked against every `pyproject.toml`, `requirements.txt` and lockfile (`uv.lock`, `poetry.lock`, `pdm.lock`) between the file and the workspace root (monorepo packages), not only the root's; a lockfile lists packages installed through another dependency. `posixpath`, `ntpath` and other missing standard-library modules are recognized. An import matches a declared distribution when its name is a run of the distribution's words (`airflow` from `apache-airflow`, `pydantic_ai` from `pydantic-ai-slim`) or the distribution adds a `py` prefix (`jwt` from `pyjwt`), or the import joins two or more consecutive words of the distribution (`opensearchpy` from `opensearch-py`). Sibling modules and packages next to the file, the directories above it (`src/airflow/` for `import airflow`, `tests/unit/` for `import unit`) and directories under a `src/` directory up to three levels deep count as first-party. Test files may import `pytest` and `pytest_*`. `pyproject.toml` dependency lists are read per section (`[project]`, `[project.optional-dependencies]`, `[dependency-groups]`, Poetry tables) instead of collecting every quoted string. Any module the repository defines (a `name.py` file or a package directory with `__init__.py`, at any depth) and the directories holding the change's own `.py` files count as first-party, so a test that reaches repository code through `sys.path` or a conftest is not flagged. The first-party scan skips hidden directories, `venv`, `site-packages`, `dist-packages`, `node_modules` and `__pycache__`, so a local virtualenv no longer hides undeclared third-party imports, and `.git` no longer uses up the scan budget. The scan reaches 12 levels and 200,000 paths (Apache Airflow tracks about 20,000 paths, 3,000 of them deeper than eight levels) and runs only when the change touches a `.py` file.
- **`invariant`:** `TBD`, `FIXME` and `XXX` (and custom `placeholder_words`) are placeholders only inside a comment, and not when quoted (`"TBD"`, `` `FIXME` `` names the marker). Before this, any upper-case `XXX` in code or data (for example a masked value `"XXX"`) blocked the change.
- **`invariant.placeholder-test`:** tautologies (`assertTrue(true)`, `assertEquals(true, true)`, `expect(true).toBe(true)`, Python `assert True`) are matched only in executable code. String literals (single, double, triple-quoted, Java text blocks, JavaScript templates) and comments are blanked first, and the pattern is case-sensitive, so the text `"assert true"` in a test name or scenario table no longer reads as Python's `assert True`. Found on Apache Spark: [#60559](https://github.com/apache/spark/pull/60559) and [#61550](https://github.com/apache/spark/pull/61550) were blocked for `Seq("raise error", "assert true", ...)` and `case "assert true" =>` in `RewriteMergeIntoTableSuite.scala`; both pass with this change and no other finding changes. The three real tautologies in our benchmark sets (apache/kafka#22464 `assertTrue(true);`, apache/airflow#58111 and #59167 `assert True`) are still blocked, and 25 recent Spark PRs score the same before and after. Details and the comparison script: [`benchmarks/placeholder-test-validation/`](benchmarks/placeholder-test-validation/README.md).
- **`security`:** values that describe themselves (`api_key = "my-secret-key"`, `"test-token"`), placeholder or low-entropy (`< 3.0` bits/char) assigned-secret values, private-key headers followed by `...` or `<` (also after an escaped `\n` in a string literal), tokens ending in `EXAMPLE`, and tokens with a run of 6 sequential letters or digits are not reported.
- **`test-adequacy`:** functions named `test_*` nested inside another function (also after a multi-line signature, and methods of a class defined inside a test) and `@pytest.fixture` functions are not tests. `pytest.warns(`, `check=True`, `warnings.simplefilter("error", …)`, a call to a same-file Python helper that asserts, and a test name that states the call must not raise (`…_passes`, `…_does_not_…`, `…_accepts_…`, `…_ignores_…`, `…_no_error`) count as verification, and so does testify `require.*(` in Go. An unindented triple-quoted code fixture inside a test no longer ends the test body before its assertions. For `test("name", async ({ page }) => { … })` the body is the callback, not the destructured fixtures. `pytest.skip`, `self.skipTest`, `t.Skip` and `it.skip(cond, …)` under an `if`/`else`/`except` guard are not reported as weakened tests.

### CI and workflow templates

- **Node.js 24 actions:** GitHub has deprecated Node.js 20 for actions. The composite `action.yml` now pins `actions/setup-java` v6.3.0, and this repository's workflows, the triage preset, the `aiv init` workflow, the example project and the docs use `actions/checkout` v7.0.1, `actions/github-script` v9.0.0, `actions/upload-artifact` v7.0.2, `actions/download-artifact` v8, `aws-actions/configure-aws-credentials` v6.3.3 and the Pages actions `configure-pages` v6, `upload-pages-artifact` v5 and `deploy-pages` v5. Pinned references stay pinned to commit SHAs. Inputs and outputs of `action.yml` are unchanged. These versions need Actions runner 2.327.1 (2025) or later; GitHub-hosted runners and self-hosted runners that take GitHub's required runner updates already meet it. `checkout` v7 refuses to check out a fork PR's code in `pull_request_target` and `workflow_run` workflows. The workflows here check out the base or default branch, so they are not affected.

### Docs

- **Apache Airflow 6-month report:** the 2 PRs that crashed the `dependency` gate (#69202, #74848) were rescored with the released 3.0.3 and now pass: 7,888 passed, 238 blocked, 915 unscored, 334 errors.

### Maintainer-facing

- **Benchmark scripts:** `score_iceberg_1yr.py` marks a PR whose patch only partly applies to the rebuilt workspace as `unscored` (`patch_apply_partial`). Before this, the file with rejected hunks was scored and could fail `syntax`. The rebuilt workspace also gets the Python manifests and lockfiles above each changed Python file, and the `src/<package>` directories, from the base commit, as a real checkout has them.

## 3.0.3

### User-facing

- **Maven Central:** this release is `io.github.vaquarkhan:aiv-cli:3.0.3`. The Action tag is `v3.0.3` with `aiv-version: 3.0.3`, and the container image is `ghcr.io/vaquarkhan/aiv-cli:3.0.3`.

- **`dependency`:** relative Python imports (`from . import x`, `from .. import Self`, `from .pkg import y`) are treated as first-party code. Before this, `from .. import Self` stopped the run with exit code 2 (`Index 0 out of bounds`), and `from .pkg import y` was checked as an empty module name.

### Docs

- **Apache Airflow 6-month report:** every `apache/airflow` PR created 2026-06-19 to 2026-12-19 (9,375 processed), scored with all 23 gates. Published at `docs/airflow-proof/` and `demos/airflow/proof-6mo/`, and linked from the benchmark, demos and start pages. The README there lists what has not been reviewed: no calibration pass yet, 271 PRs with a changed file over 2 MiB, 63 timeouts, and 2 crashes in the `dependency` gate.

### Maintainer-facing

- **Release:** new manual workflow `publish-image.yml` publishes `ghcr.io/vaquarkhan/aiv-cli:<version>` for an existing release from the JAR attached to it (checked against the attached `.sha256`). The 3.0.2 release run created the GitHub Release and JAR attestation, but GHCR denied the image push; `ghcr.io/vaquarkhan/aiv-cli:3.0.2` was then published with this workflow.
- **Maven Central:** `central-publishing-maven-plugin` 0.6.0 to 0.12.0. 0.6.0 uploaded and published 3.0.2, then failed the run because it could not read the `warnings` field in the Central Portal status reply.
- **Benchmark scripts:** `benchmarks/iceberg-1yr` scripts take `AIV_BENCH_*` environment variables for other repositories, rescore only error rows with `AIV_BENCH_RESCORE=error`, keep the last `ERROR` line as the error reason, split the per-PR CSV into parts under 2 MiB, and pack the report's row data so the HTML stays under 2 MiB.

## 3.0.2

### User-facing

- **Maven Central:** this release is `io.github.vaquarkhan:aiv-cli:3.0.2`. The Action tag is `v3.0.2` with `aiv-version: 3.0.2`, and the container image is `ghcr.io/vaquarkhan/aiv-cli:3.0.2`.

- **`syntax`:** YAML is composed without constructing objects, so application tags such as mkdocs `!ENV` and `!!python/name:` no longer read as parse errors.
- **`test-adequacy`:** `assertion-free-test` now follows same-file helper calls, counts `validate*(` calls as verification, skips the continuation lines of multi-line annotations (`@EnumSource(` ...), and skips `@Disabled` / `@Ignore` tests.
- **`invariant`:** a file in the diff with no added lines (deletion-only) has no added surface, so pre-existing text no longer triggers placeholder or artifact rules.
- **`pr-metadata`:** new opt-in `allow_area_prefixes: true` accepts capitalized area labels such as `Build:`, `CI:`, `Docs:` or `Core, Data, Spark:` (Apache Iceberg style). It defaults to `false`, so existing behavior is unchanged. Lowercase conventional prefixes such as `feat(core):` are still flagged.
- **`test-adequacy`:** the word `snapshot` no longer counts as an assertion by itself, so a test that only calls `new SnapshotRetention(...)` is flagged as assertion-free. Snapshot matchers such as `toMatchSnapshot(`, `MatchSnapshot(` and `cupaloy.SnapshotT(` still count.
- **`doc-integrity`:** the path-mention index skips `.git`, `target`, `build`, `node_modules` and similar directories, and counts only the text files it reads toward its 500-file limit. Before this, `.git` entries could use up the limit, and paths mentioned elsewhere in large repositories were reported as possible fabrications.
- **Action:** the `base-ref` input description no longer contains a `${{ }}` expression. Current GitHub runners reject the `github` context there, and the action failed to load.
- **`aiv init --workflow`:** also writes a starter `.github/workflows/aiv.yml` pinned to the running CLI version (`@v<version>` plus `aiv-version`), with check annotations, labels and the findings comment turned on. An existing workflow file is left unchanged. Without `--workflow`, `init` behaves as before.
- **Scheduled triage:** `presets/triage/aiv-triage-schedule.yml` runs `aiv triage snapshot`, `replay` and, only when the repository variable `AIV_TRIAGE_APPLY_LABELS` is `true`, `apply --approve-labels` on a weekly schedule. By default it only writes proposals to the job summary. Close and draft proposals are never applied.
- **`test-adequacy`:** new advisory `test-adequacy.weakened-test`, on by default (`check_weakened_tests`). It reports a change that removes more tests than it adds (tests moved between files are not reported), removes assertion lines from a test file that gains none, or adds a skip or focus marker such as `@Disabled`, `@pytest.mark.skip`, `pytest.skip(`, `it.only(` or `t.Skip(`. Conditional skips (`skipif`) are not reported. `aiv triage readiness` maps it to `aiv:needs-tests`.
- **`build-smell`:** new advisory `build-smell.ci-weakened`. It reports added CI lines that hide failures (`|| true`, `|| exit 0`, `set +e`, `continue-on-error: true`, `allow_failure: true`), test skips in any build file (`-DskipTests`, `-Dmaven.test.skip=true`, `<testFailureIgnore>true<`, Gradle `-x test`), test commands removed from a CI file, and deleted CI files. `build-smell` stays off by default.
- **Docs:** `/aiv skip` is described consistently as never honored (`docs/ARCHITECTURE.md`, the Pages home page, the `init` config comment and the `skip_allowlist` warning had described an allowlist that the code no longer applies). Deployment and quickstart guides now say the AIV check must be required in branch protection or a ruleset.
- **Release provenance and container:** the GitHub release workflow attaches `aiv-cli-<version>.jar.sha256`, records a SLSA build-provenance attestation for the JAR, and publishes `ghcr.io/vaquarkhan/aiv-cli:<version>` (and `latest`) built from the same JAR, with its own attestation. Verify with `gh attestation verify`. The root `Dockerfile` default version is kept in step by `scripts/sync-action-version`, and both images trust a mounted workspace for Git.
- **`pr-metadata`:** PRs opened by bots are not checked for title and body. New `exempt_authors` (default `*[bot]`, `dependabot`, `renovate`, `github-actions`; an empty list checks everyone). The Action exports the author as `AIV_PR_AUTHOR`. Other gates still check the diff. On the Iceberg run, 453 of 453 bot PRs had been labeled `aiv:needs-intent`; replayed with this default, 18 keep it (from change-policy rules).
- **`test-adequacy`:** `missing-tests` skips a production file whose diff only changes comments or blank lines (Javadoc, license headers, comment typos). New key `ignore_comment_only_changes`, default `true`.
- **`doc-integrity`:** a Markdown link or path mention that is not a valid path on the host OS (for example `\\Footnotes` or `[https://...` on Windows) is skipped. Before, it stopped the whole run with exit code 2 (8 PRs in the Iceberg run).
- **`design`:** when the diff carries a unified patch, `forbidden_calls` are reported only on added lines, and the finding points at that line. Before, a forbidden name anywhere in a touched file failed the change, including lines the change did not write. `required_calls` are still checked on the whole file.
- **Action:** new input `mode`. `gate` (default) behaves as before. `shadow` also comments the findings and labels advisory PRs, and keeps the step green when a gate would block; exit code 2 still fails. The step now writes its report outputs before it exits.
- **Evidence:** a one-year Apache Iceberg run (3,767 PRs) found these false positives on merged PRs; the report is in `demos/iceberg/proof-1yr/` and on the Pages site at `iceberg-proof/`. The report now lists why each unscored PR was not scored and a readiness replay with the 3.0.2 defaults. The harness rebuilds only the files a PR touches, so `missing-tests` there cannot see tests elsewhere in the repository; in a full checkout 375 of the 1,794 flagged PRs would not get that finding.
- **Docs and Pages:** removed stale text found in a full review. The README gate and module tables list all 23 gates and 31 modules. Gate summaries name `test-adequacy.weakened-test` and `build-smell.ci-weakened`. `package-existence` and `design` are shown as blocking at the default severity, which matches the code. Tutorials use `@v3.0.2` with `aiv-version` and the `deterministic_findings_*` keys and flags (the `ai_slop_*` names are listed as legacy aliases). The remaining allowlist wording for `/aiv skip` is gone from the docs and two diagrams. The gates reference uses the real `rules` and `external` config shapes. The Pages start page's links work again. Iceberg figures on every page match the published report. Em dashes are removed from the Pages HTML.

## 3.0.1

### User-facing

- **Pages:** the home page adds the review-queue, end-to-end, and 23-gate pictures, with the shipped limits written beside each picture.
- **Tests:** `change-category` tests inject the title environment, so a shell `AIV_PR_TITLE` cannot change a unit-test verdict. The gate still reads `AIV_PR_TITLE` in a real run.
- **Maven Central:** this patch release is `io.github.vaquarkhan:aiv-cli:3.0.1`.

## 3.0.0

### User-facing

- **Review-readiness facts:** `change-policy` pack `oss-maintainer` now warns on an external change of 200+ source lines with no linked issue (`external-unlinked-source-change`). A linked issue is not treated as proof the issue was accepted.
- **Test linkage:** `test-adequacy.unreferenced-change` (advisory) fires when production and test files both change and no changed test mentions a changed production symbol. Lexical only; not a mutation check.
- **Triage capture:** `aiv triage snapshot` writes `aiv-triage-snapshot/1` from GitHub. Read-only; replay remains side-effect free.
- **Preset:** `aiv init --preset oss-maintainer` enables advisory PR metadata, change-policy, and review-routing for high-volume queues. The preset asks change-policy for `Why` and `How was this tested` sections.
- **Review-cost facts:** `oss-maintainer` warns on a small-intent title that adds public surface (`public-surface-small-intent`) and on a 50+ line source change whose description does not say what was run (`missing-verification-note`). Both stay advisory. A verification note is not a mutation check, and public surface does not decide whether the change is worth keeping.
- **Coverage ingest:** optional `test-adequacy` `coverage_report` (JaCoCo XML or LCOV) emits advisory `test-adequacy.uncovered-change` when an added production line has zero hits. A missing report is skipped. This is coverage evidence, not a mutation check.
- **Triage capture:** snapshot also records `author.prior_merged_prs` from GitHub search when that call succeeds. A failed search leaves the fact unset.
- **Burst hold:** replay can propose `hold-author-burst` from snapshot timestamps. The starter policy keeps the rule disabled until a repository's replay agrees with maintainer outcomes. The hold is a queue fact, not an authorship verdict.
- **Readiness labels:** `aiv triage readiness` maps a gate JSON report to `aiv:review-ready` or `aiv:needs-intent` / `aiv:needs-tests` / `aiv:needs-issue` / `aiv:needs-fix`. Local only.
- **Label apply:** `aiv triage apply --approve-labels` applies only `add-label`, `remove-label`, and `mark-ready` from a replay result. Close, draft, and rebase proposals are skipped.
- **Attestation:** `aiv attest` appends a voluntary human-review record bound to an `evidence_digest`. The record is tamper-evident. It is not an identity proof.
- **Agent instructions:** `AGENTS.md` tells a contributor agent to run `aiv verify` before opening a pull request and to stop when the change is not review-ready.
- **Docs:** product guides now describe snapshot, readiness labels, approved label apply, coverage ingest, attest, and the `oss-maintainer` preset.
- **Advisory gates:** `deadcode`, `build-smell`, `tangled-change`, `review-effort`, and `change-category`. All five are off by default and never block unless a repository later promotes severity. The reactor now has 23 gate ids, 22 plugin modules, and 31 child modules.
- **Demos and Pages:** Airflow and Iceberg demo policies, a Gates site section, and GitHub Pages link fixes for pretty URLs.
- **Benchmark run controls:** `run-e2e-benchmark.py run` accepts `--max-seconds`, `--resume`, and `--case-timeout`. Default `--limit` stays 0 so the published full-corpus reproduce command still scores every case.
- **Pages:** the home page now explains the problem, the engine, the 23 gates, and then the benchmark. Architecture, catalog, trust, module, and flow diagrams are redrawn as readable SVGs.
- **Roadmap:** the README roadmap lists future work only. Shipped gates, the verify contract, Copilot handoff, and the audit chain are not repeated as planned items.
- **Docs:** the tutorial, documentation map, and release checklist now point at the SVG architecture and the 23-gate policy.
- **Maven Central:** `io.github.vaquarkhan:aiv-cli:3.0.0` is published. Pages download text now points at that jar.

## 2.0.0

### User-facing

- **v2 trust boundary:** configuration is read from one pinned base-commit OID; the complete `.aiv/` tree (including ignored files) is compared, symlinks/escapes are rejected, and policy blobs are materialized into an immutable per-run snapshot consumed by design, rules, baselines, evidence digests, and audit `policy_commit`. `--require-trusted-config` / `--require-trusted-policy` fail closed; `[CONFIG-CHANGE]` and `[POLICY-FALLBACK]` remain visible. `/aiv skip` is disabled: author email plus a generic good-signature flag does not authenticate an approved signer, so every attempt emits `[SKIP-IGNORED]` and the gates run.
- **New gates:** `test-adequacy` (assertion-free added tests hard; missing tests advisory), `package-existence` (PyPI / npm / Maven Central lookups; UNVERIFIED reported, never hidden), `duplication` (advisory), `external` (runs trusted tools, ingests SARIF as `external.<tool>.<rule>`), `rules` (generic YAML rule engine with shipped packs; `airflow` pack ships), `jev` (opt-in, advisory-only decision-model questions; the only gate that calls a model, never blocks), `review-routing` (default off; deterministic review tier from paths/lines/files, never fails, `--label-review-tier`), `change-policy` (default off; declarative PR-shape policies over deterministic facts, `warn` until promoted). 18 gate ids across 17 plugin modules; 26 child modules.
- **Triage replay:** `aiv triage replay --input <aiv-triage-snapshot/1> --policy <aiv-triage-policy/1>` writes `aiv-triage-result/1` action proposals offline (no GitHub, no model, no environment, `mode: dry-run`, `side_effects: []`). Starter policy `presets/triage/oss-maintainer.yaml`.
- **Report schema:** `--output-json` is now `schema_version: 3`, adding `partition` and a unique `result_key` (`id:partition`) so a gate that emits both hard and advisory findings is unambiguous.
- **Tamper-evident audit:** `--audit-log` / `audit_log` / `AIV_AUDIT_LOG` append each run to a SHA-256 hash chain (`aiv-audit`, now wired into the CLI); the `[AUDIT]` anchor line goes to stdout, the JSON report and the PR comment. `aiv audit verify <log> [--expect-head]`. New notices `[SKIP-IGNORED]` and `[SUPPRESSED]` make override attempts visible.
- **Evidence report:** `aiv report` (`aiv-report`): static HTML with per-rule calibration from reviewer labels, override counts, JSONL export; DuckDB queries in `docs/reports/aiv-audit.duckdb.sql`.
- **Proposals:** `aiv proposal check|scan` (`aiv-proposal`) for KIP, FLIP and SPIP on Confluence, JIRA and files; pilot on 80 proposals in `benchmarks/proposal-pilot/`.
- **Fixes:** config-requested GitHub publication no longer fails local runs; git and external-tool timeouts kill the process tree and no longer surface as a Windows file-locking error; 106 source files carried an ASF contributor header although this is not an ASF project, now `Copyright 2026 Vaquar Khan` with `SPDX-License-Identifier: Apache-2.0`.
- **Deterministic findings publication:** `--label-deterministic-findings [name]`, `--comment-deterministic-findings`; config `deterministic_findings_pr_label`, `deterministic_findings_pr_comment`, `deterministic_findings_label_gates`, `deterministic_findings_label_rules`; legacy AI-SLOP names remain aliases during v1. The comment states the findings are deterministic and do not claim authorship.
- **Configurable gates:** invariant (`placeholder_words`, `disabled_rules`, `extra_artifact_patterns`), security (`entropy_threshold`, `disabled_rules`, `allow_patterns`, `extra_patterns`), license-header (`header_markers`, `generated_markers`, `file_extensions`, `exclude_paths`).
- **Presets:** `asf` (every gate explicit) and `airflow` (advisory-only pilot: `rules` with the airflow pack, ruff AIR via `external`).
- **Docs and product assets:** [DEVELOPER-CONFIGURATION.md](docs/DEVELOPER-CONFIGURATION.md), [DEVELOPER-GUIDE.md](docs/DEVELOPER-GUIDE.md), [AIDLC.md](docs/AIDLC.md), [MCP.md](docs/MCP.md), and the validated sales deck (no longer published in this repository). The full module README set and generated architecture/gate/trust visuals describe the hardened immutable-policy design.
- **Inline suppressions:** `// aiv-disable-next-line`, `aiv-disable-line`, and file-level `aiv-disable` (optional rule id / prefix). See [DEVELOPER-CONFIGURATION.md](docs/DEVELOPER-CONFIGURATION.md).
- **Config presets:** `java -jar aiv-cli.jar init --preset agent-paste-strict|java-ci|minimal` ([`presets/`](presets/)).
- **Docker + wrappers:** [`Dockerfile`](Dockerfile) (Central JAR), [`scripts/aiv.sh`](scripts/aiv.sh) / [`scripts/aiv.ps1`](scripts/aiv.ps1).
- **CI snippets:** GitLab CI, Azure Pipelines, and pre-push examples in [`docs/CI-SNIPPETS.md`](docs/CI-SNIPPETS.md).
- **Demo seed:** [`demos/public-seed/`](demos/public-seed/) minimal PASS/FAIL fixtures for local smoke (public live demo remains [aiv-airflow-bench](https://github.com/vaquarkhan/aiv-airflow-bench)).
- **Syntax depth:** JS/MJS/CJS via `node --check`; TS via `node --experimental-strip-types --check` when available; Go via `gofmt` stdin. Missing toolchains skip (precision-first). JSX/TSX skipped.
- **PR review comments:** `--publish-pr-comments` posts line comments with deterministic fix hints (no LLM).
- **In-memory / agent diff:** `--diff-json <path>` + [`MemoryDiffProvider`](aiv-adapter-git) (see [docs/MCP.md](docs/MCP.md)).
- **`aiv verify` (agent / MCP entry point):** reads one JSON request and writes a single JSON verdict object to stdout (diagnostics to stderr), so an MCP server, a CI step, or another tool (e.g. mcp-test-harness, aegis-mcp-gateway) can call it in one line regardless of language. Deterministic `evidence_digest` (SHA-256 of the request), optional `--policy-ref` trust boundary, optional `--audit-log` hash-chain record. Logs now go to stderr so stdout is always machine-parseable. See [docs/MCP.md](docs/MCP.md).
- **Mechanical `--fix`:** opt-in removal of conflict markers and known elision lines only; then re-evaluates with cleaned contents.
- **Security heuristics (FP-disciplined):** GitHub fine-grained `github_pat_`, OpenAI `sk-proj-`, Anthropic `sk-ant-`, SendGrid `SG.…`, plus keyword-bound high-entropy password/secret assignments (Shannon ≥ 4.5; placeholders skipped). Still off by default.
- **Security gate:** additional high-precision shapes: Stripe `sk_live_`, npm `npm_`, Google `AIza` (still off by default).
- **Baseline suppressions:** `baseline: .aiv/baseline.txt` or `--baseline path` (lines `rule_id|file` or `rule_id|file|message substring`).
- **Security gate (`aiv-plugin-security`):** optional added-line secret tripwire (AWS/GitHub/Slack/private key/assigned secrets). Off by default.
- **Corpora:** `benchmarks/true-positive/` + `benchmarks/high-breakage/run-demo.ps1`.
- **Pre-commit (shift-left):** `.pre-commit-hooks.yaml` + `scripts/aiv-pre-commit.sh` / `.ps1`.
- **Invariant hard path (unslop-style):** AI edit-artifacts and provenance on **added lines**; `invariant.placeholder-test`.
- **Airflow E2E benchmark + HTML reports:** [`benchmarks/airflow/`](benchmarks/airflow/) research harness; public results at [aiv-airflow-bench](https://github.com/vaquarkhan/aiv-airflow-bench) / [Pages](https://vaquarkhan.github.io/aiv-airflow-bench/).
- **Advisory PR label:** When gates use `severity: warn`, `--label-pr-on-advisory` applies a GitHub PR label (default `aiv:advisory`) and removes it on clean runs. Config: `advisory_pr_label`, `advisory_label_gates`. Composite action inputs: `label-pr-on-advisory`, `advisory-pr-label`.
- **Syntax gate (`aiv-plugin-syntax`):** parse-validity pre-gate for changed Java, Python, YAML, and JSON. Precision-first skips for missing Python toolchain, Helm/Jinja templates, `tsconfig*.json` (JSONC), and `.java` files that are actually Dockerfiles (`#` first line). Rule id: `syntax.parse`. `aiv explain syntax`.
- **Dependency gate:** Python **stdlib** allowlist and **first-party** package scan (top-level dirs with `__init__.py`) so legitimate Airflow-style imports are not false-flagged.
- **Invariant gate:** **AI edit-artifact** rule on code files only (`invariant.ai-edit-artifact`: elision markers, assistant chatter, SEARCH/REPLACE blocks), in addition to merge-conflict and TBD/FIXME/XXX checks.
- **Two-stage CI:** [`.github/workflows/copilot-review.yml`](.github/workflows/copilot-review.yml) requests advisory Copilot review only after **AIV Gate** succeeds; [`.github/copilot-instructions.md`](.github/copilot-instructions.md) steers generation. See [docs/pipeline-aiv-copilot.md](docs/pipeline-aiv-copilot.md).
- **Docs:** [ARCHITECTURE.md](docs/ARCHITECTURE.md), [DEVELOPER-GUIDE.md](docs/DEVELOPER-GUIDE.md), deepened [TUTORIAL.md](docs/TUTORIAL.md), diagrams under `docs/images/`.

### Maintainers

- Reactor module `aiv-plugin-syntax` registered in root and `aiv-cli` POMs (ServiceLoader discovery in the shaded JAR).
- New modules `aiv-plugin-test-adequacy`, `aiv-plugin-package-existence`, `aiv-plugin-duplication`, `aiv-plugin-external`, `aiv-plugin-rules`, `aiv-plugin-jev`, `aiv-report`, `aiv-proposal`. Every module now has a README. `JsonLite` (strict JSON reader/writer, no dependency) moved to `aiv-api` (`io.github.vaquarkhan.aiv.util`). The short-lived `aiv-plugin-airflow-dag` module was replaced by the generic `rules` engine plus the `airflow` rule pack before release.

## 1.0.4 - 2026-04-19

### Breaking changes

- **Maven artifact rename:** `io.github.vaquarkhan:aiv-plugin-design-lucene` is now **`io.github.vaquarkhan:aiv-plugin-design`** (same Java packages). Update any explicit dependency or BOM entry that referenced the old artifact id.
- **`--output-json` consumers:** JSON reports moved from **`schema_version: 1`** (1.0.3) to **`schema_version: 2`** in 1.0.4. Tooling that assumed the v1 shape must be updated; see this changelog’s 1.0.4 structured JSON bullet for the new fields.

### User-facing

- **SARIF:** `--output-sarif <path>` writes SARIF 2.1.0 for GitHub Code Scanning and compatible viewers.
- **Structured JSON:** `--output-json` reports use **`schema_version: 2`**. Top-level **`doctor_mode`** (`true`/`false`) flags informational **`doctor`** runs so CI can ignore `passed` when tuning. Each gate includes a **`findings`** array with `rule_id`, `file`, `start_line`, optional range columns, and `message` (for SARIF, dashboards, and tooling).
- **SARIF run properties:** Each run includes **`properties.doctorMode`** (boolean) for the same distinction.
- **GitHub Checks:** `--publish-github-checks` creates a Check run with inline annotations from findings. Requires `GITHUB_TOKEN`, `GITHUB_REPOSITORY` (`owner/repo`), and `GITHUB_SHA` or `AIV_GITHUB_HEAD_SHA`. Optional: `AIV_GITHUB_CHECKS_URL` or JVM property `aiv.github.checks.url` to override the Checks API URL (e.g. testing).
- **Composite action:** [action.yml](action.yml) default `aiv-version` is **1.0.4**.

### Maintainers

- Full reactor and modules version **1.0.4**; documentation and install script examples updated to match.

## 1.0.3 - 2026-04-19

### User-facing

- **Positioning:** README leads with a single product sentence; Apache License 2.0 is clarified as the *license*, not an Apache Software Foundation incubation project.
- **Why not PMD / Semgrep:** See [docs/WHY-NOT-PMD-SEMGREP.md](docs/WHY-NOT-PMD-SEMGREP.md) and the comparison table at the top of the README.
- **Install without building:** [scripts/install-aiv.sh](scripts/install-aiv.sh) downloads the shaded CLI from Maven Central.
- **Version alignment:** [docs/MAVEN-VERSION.md](docs/MAVEN-VERSION.md) documents `${project.version}`, Central coordinates, and `mvn help:evaluate`; [scripts/print-maven-version.sh](scripts/print-maven-version.sh) prints the reactor root version for scripts.
- **Structured output:** `--output-json <path>` writes a versioned JSON report (`schema_version: 1`) for CI and dashboards.
- **Exit codes:** `0` = success, `1` = gate failure, `2` = invalid configuration or arguments, `3` = git subprocess failure. Optional `--warnings-exit-code N` (e.g. `4`) when the run **passed** but emitted **notices** (e.g. oversized files skipped) - for pipelines that need to branch on degraded runs.

### Maintainers

- Unit test coverage for `RecordingReportPublisher` (delegation and last result).
- Composite [action.yml](action.yml) default `aiv-version` updated to **1.0.3**.
- Example workflow prefers downloading the published JAR instead of cloning and running `mvn verify` for every PR check.

### Not in this release

See [README Roadmap](README.md#roadmap) (near term / later). Do not advertise estimated CI-cost savings.
