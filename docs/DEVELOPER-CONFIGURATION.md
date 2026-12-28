# Configuration reference

This is the complete reference for `.aiv/config.yaml`, the rule files it points to, the CLI flags, and the environment variables. Every gate is configured through the same shape, so you can tune AIV to your repository without changing code.

**Author:** Viquar Khan

---

## 1. File layout

```text
your-project/
  .aiv/
    config.yaml          # which gates run, their settings, severity, publication
    design-rules.yaml    # forbidden / required patterns (design gate)
    doc-rules.yaml       # documentation rules (doc-integrity gate)
    baseline.txt         # optional known findings (rule_id|file per line)
    rules/
      team.yaml          # generic project/framework rule packs
  .github/workflows/aiv.yml
```

Where policy is read from matters. For a real Git diff AIV pins the base ref once to a commit OID, reads configuration from that commit, and materializes the complete `.aiv/` tree into a private immutable snapshot. Design rules, generic rules, documentation rules, and baselines consume the same frozen bytes. Workspace and `--diff-json` runs copy `.aiv/` once for internal consistency. `--require-trusted-config` refuses missing base policy, ignored/untracked extras, symlinks, path escapes, and any live-tree difference. Non-strict fallback emits `[POLICY-FALLBACK]`; `--config-from-workspace` is an explicit opt-out.

---

## 2. Shape of a gate entry

```yaml
schema_version: 1
gates:
  - id: <gate-id>          # one of the ids in section 4
    enabled: true          # false disables the gate entirely
    severity: fail         # fail (default) blocks CI; warn reports only
    config:                # gate-specific keys, see section 4
      key: value
```

<a id="default-gates"></a>
**Which gates run by default.** There are two different defaults:

| Situation | Gates that run | Blocking | Advisory |
|---|---|---|---|
| No `.aiv/config.yaml` at all (zero-config, and the config `aiv init` writes without a preset) | 10 | `syntax`, `invariant`, `dependency`, `package-existence`, `security` | `test-adequacy`, `design`, `density`, `cohesion`, `duplication` (`severity: warn`) |
| A config file that does not list a gate | that gate is on unless it is one of the 14 default-off ids below | per the gate's own default (`fail`) | |

The 14 default-off ids for a gate a config file omits: `doc-integrity`, `security`, `license-header`, `pr-metadata`, `external`, `rules`, `jev`, `review-routing`, `change-policy`, `deadcode`, `build-smell`, `tangled-change`, `review-effort`, and `change-category`. So a hand-written config that leaves out `security` turns it off, while running with no config keeps it on and blocking. For predictable production behavior, list all 23 gate ids or start from a shipped preset, which names every gate explicitly.

Rules that apply to every gate:

- A gate absent from a partial list follows the second row of the table above.
- `severity: warn` turns a failed result into an advisory result. Advisory results are printed, written to JSON and SARIF, can trigger a PR label, and never change the exit code. Any other value behaves as `fail`.
- `config` is a free map. Unknown keys are ignored. Wrong types fall back to the default for that key, except regex lists, which fail the run with a clear message when a pattern does not compile.
- Two gates return mixed results on their own: `test-adequacy` returns `missing-tests` findings as advisory even when the gate severity is `fail`, and `package-existence` returns `UNVERIFIED` findings as a passing result unless `strict: true`.

Shared keys accepted by the gates that scan source files (`density`, `design`, `invariant`, `duplication`, `license-header`):

| Key | Type | Meaning |
|---|---|---|
| `file_extensions` | list | Extensions to scan, with or without the leading dot. Replaces the gate default. |
| `languages` | list | Alternative to `file_extensions`: `java`, `kotlin`, `python`, `go`, `rust`, `scala`, `javascript`, `typescript`, `c`, `cpp`, `ruby`, `shell`. |

---

## 3. Global keys (top level of `config.yaml`)

| Key | Type | Default | Meaning |
|---|---|---|---|
| `schema_version` | integer | `1` | Must be `1`. |
| `exclude_paths` | list of globs | empty | Repository-relative globs removed from every gate. `**` is supported; negation is not. |
| `fail_fast` | boolean | `false` | Stop at the first blocking gate instead of collecting all findings. |
| `gate_timeout_seconds` | integer | `0` | Per-gate time limit. `0` means unlimited. When a gate exceeds the limit, the run continues and the gate is listed under `not_checked` as `SKIPPED`. |
| `baseline` | string | none | Path to a baseline file. Findings listed as `rule_id|file` are ignored. |
| `skip_allowlist` | list of emails | empty | Parsed for compatibility and has no effect. `/aiv skip` is never honored; every attempt is reported as `[SKIP-IGNORED]`. |
| `advisory_pr_label` | string | `aiv:advisory` | Label applied by `--label-pr-on-advisory` when advisory findings exist. |
| `advisory_label_gates` | list | `design, invariant, density, cohesion` | Gates whose advisory findings trigger `advisory_pr_label`. |
| `deterministic_findings_pr_label` | string | none | When set, AIV applies this label (for example `aiv:findings`) to the pull request whenever the selected deterministic findings exist, and removes it when they do not. The label states that configured evidence needs review. It does not claim AI authorship. Legacy alias: `ai_slop_pr_label`. |
| `deterministic_findings_pr_comment` | boolean | `false` | When true, AIV creates or updates one PR comment listing the selected findings with rule, file, line, severity and a fixed remediation hint, and deletes the comment when no findings remain. Legacy alias: `ai_slop_pr_comment`. |
| `deterministic_findings_label_gates` | list | empty (all failed gates) | Gate ids whose findings qualify for the label and comment. Legacy alias: `ai_slop_label_gates`. |
| `deterministic_findings_label_rules` | list | empty (all rules) | Rule ids or families (`security.*`) that qualify. Combined with the gate list using AND. Legacy alias: `ai_slop_label_rules`. |
| `coverage_policy` | mapping | off | Fail the run when a gap in `not_checked` is not explicitly approved. See [Coverage policy](#coverage-policy-fail-when-part-of-the-change-was-not-checked). |
| `max_seconds` | number | `600` | Wall-clock budget for deterministic gates and optional adjudication. A gate still running at the deadline and every later gate become visible skipped checks. Adjudication uses only the remaining time; if it is skipped or stopped, advisory findings remain visible. Diff capture and report publication are outside this budget. `0` disables the budget. `AIV_MAX_SECONDS` overrides it. |
| `review_router` | mapping | built-in thresholds | Shape-first disposition thresholds: `deep_review_files: 50`, `deep_review_lines: 150`, `focused_contaminated_files: 100`, `contaminated_files: 300`, `min_routing_signals: 2`, and `size_routing: true`. Set `size_routing: false` to compare/use a signal-only router. Read from the protected base ref. The line threshold is explicit because measured review effort follows changed lines more closely than the AIV advisory signals. |
| `pr_facts` | string | none | Path to Jinx/triage queue facts. Relative paths resolve under the workspace. Facts only route to `TRIAGE_POLICY`; they never block. CLI `--pr-facts` and `AIV_PR_FACTS` supply the same input. |
| `pr_facts_max_age_minutes` | integer | `1440` | Reject a fact file with an older `generated_at`. Repository, PR and head bindings are also checked when present. |
| `audit_log` | string | none | Append every run to this hash-chained, tamper-evident audit log (relative to the workspace). Read from the base ref like every other key, so a PR cannot redirect or disable its own record. `--audit-log` and `AIV_AUDIT_LOG` override it. See [EVIDENCE-AND-PROPOSALS.md](EVIDENCE-AND-PROPOSALS.md). |

Example of a focused publication policy:

```yaml
deterministic_findings_pr_label: aiv:findings
deterministic_findings_pr_comment: true
deterministic_findings_label_gates: [invariant, security, package-existence, test-adequacy]
deterministic_findings_label_rules:
  - invariant.*
  - security.*
  - package-existence.unknown-package
  - test-adequacy.assertion-free-test
```

### Coverage policy: fail when part of the change was not checked

A run can pass while `fully_checked` is `false`: a TypeScript file that could not be verified because the embedded parser and its fallback were unavailable, an unreachable registry, a missing external tool, or `jev` without a key. Every report lists these under `not_checked`, but by default they do not fail the run. For a required production check, where a green check should mean the whole change was verified, set `coverage_policy`:

```yaml
coverage_policy:
  require_fully_checked: true
  allow_not_checked:
    - rule: syntax.unverified
      paths: ["ui/**/*.tsx"]
      reason: "checked by the project tsc job"
    - rule: jev.skipped
      reason: "JEV runs in its own workflow"
```

| Key | Meaning |
|---|---|
| `require_fully_checked` | `true` turns the policy on. Default `false`. |
| `allow_not_checked[].rule` | Rule id as it appears in `not_checked`: `<gate>.unverified` for a file a gate could not verify, `<gate>.skipped` for a check a gate skipped. Required. |
| `allow_not_checked[].paths` | Optional repository-relative globs. Matching is strict (no substring fallback), and `dir/**/*.ext` also matches files directly in `dir`. An entry with `paths` never approves a check that has no file. Without `paths`, the entry approves every item with that rule. |
| `allow_not_checked[].reason` | Why the gap is acceptable. Required, and repeated in the report. |

With the policy on, each approved gap becomes a `[COVERAGE-ALLOWED]` notice that names the reason. Any other gap fails a blocking `coverage-policy` result with one `coverage-policy.not-checked` finding per gap (file `(run)` for checks without a file), so the run exits `1`. When nothing is missing, `coverage-policy` passes. `doctor` reports the result without failing. An unknown key, a missing `rule` or `reason`, or an invalid glob is a configuration error (exit `2`). Like every global key, the policy is read from the protected base ref, so a pull request cannot relax it.

---

## 4. Gate reference

### `syntax` (hard)

Parses changed files. Java, YAML, JSON, TypeScript, TSX and JSX are parsed in process. Python, JavaScript and Go use bounded local toolchains; Python and Go process up to 200 files per tool invocation. Missing native libraries or tools, templated YAML, and `tsconfig*.json` are reported as `syntax.unverified`. A TypeScript-family result blocks only when SWC labels it `SyntaxError`; unsupported platforms remain unverified. Pre-existing parse failures and fixture/vendored source are not blamed on the change.

| Key | Default | Meaning |
|---|---|---|
| `strict_toolchains` | `false` | When `true`, any unverified external/transform syntax result blocks. |

Interpreter commands can be overridden with JVM properties such as
`-Daiv.python.command=python3`, `-Daiv.node.command=node`, and
`-Daiv.gofmt.command=gofmt`. External validators time out after 30 seconds by default; override
with `-Daiv.syntax.timeout.seconds=N`.

Rules: `syntax.parse`, `syntax.unverified`.

### `invariant` (hard)

Markers that should never reach mainline. All checks except merge conflicts run on **added lines only** when a unified diff is available.

| Key | Default | Meaning |
|---|---|---|
| `placeholder_words` | `[TBD, FIXME, XXX]` | Words treated as placeholders when they appear inside a comment. Replaces the default list. |
| `disabled_rules` | empty | Rule suffixes to skip: `merge-conflict`, `placeholder`, `ai-edit-artifact`, `ai-provenance`, `placeholder-test`. |
| `extra_artifact_patterns` | empty | Case-insensitive regexes checked on added lines of code files. Findings use rule `invariant.custom-artifact`. |
| `file_extensions` / `languages` | built-in code list | Which files count as code for artifact checks. |

Rules: `invariant.merge-conflict`, `invariant.placeholder`, `invariant.placeholder-vendored` (advisory), `invariant.ai-edit-artifact`, `invariant.custom-artifact`, `invariant.ai-provenance`, `invariant.placeholder-test`. A new placeholder marker under `vendor/`, `third_party/`, `third-party/` or `deps/` is advisory because it belongs to upstream source; other invariant rules in those folders remain hard.

### `test-adequacy` (hard for assertion-free tests, advisory for missing tests)

| Key | Default | Meaning |
|---|---|---|
| `check_assertions` | `true` | Flag test functions added by the change whose body contains no assertion, expectation, verification or exception check. A call to `assumeThat`, a helper named `runTest` or `test*`, or a `try`/`finally` smoke test counts. Sample tests stored in a Java text block are ignored. Java, Kotlin, Scala, Python, JavaScript, TypeScript, Go. |
| `require_tests` | `true` | Flag production source files changed with no test file in the diff and no conventionally named test in the workspace. A changed, asserting test with a lexical reference to the production basename also qualifies, even when its file name is broader. Always advisory. |
| `ignore_comment_only_changes` | `true` | Skip `missing-tests` for a production file whose diff only changes comments or blank lines (Javadoc, license headers, comment typos). |
| `check_test_references` | `true` | When production and test files both change, flag tests that never mention a changed production symbol. Always advisory; lexical only. |
| `coverage_report` | unset | Optional JaCoCo XML or LCOV path, relative to the workspace. Added production lines with zero hits are advisory. A missing or unreadable report is skipped. Coverage is not a mutation check. |
| `check_weakened_tests` | `true` | Flag a change that removes more tests than it adds, removes assertions from a test file that gains none, or adds a skip or focus marker (`@Disabled`, `pytest.skip`, `it.only`, and similar). Always advisory. |
| `max_workspace_files` | `20000` | Upper bound for the workspace test-file scan. |

Rules: `test-adequacy.assertion-free-test`, `test-adequacy.missing-tests`, `test-adequacy.unreferenced-change`, `test-adequacy.uncovered-change`, `test-adequacy.weakened-test`.

### `package-existence` (hard)

Every dependency newly declared in `requirements*.txt`, `pyproject.toml` (dependency arrays only), `package.json` (`dependencies`, `devDependencies`, `peerDependencies`, `optionalDependencies`) and `pom.xml` must exist in its registry. This is the hard rule. The gate also examines newly added Python, JavaScript / TypeScript, Java and Go imports after excluding runtime libraries, local code, manifests and imports already present at the base commit. A source import unknown to PyPI, npm, Maven Central's class index or `go.mod` is advisory because an index can be incomplete.

| Key | Default | Meaning |
|---|---|---|
| `strict` | `false` | Treat an unreachable registry (`UNVERIFIED`) as a failure. |
| `allow` | empty | Package, import or class names never checked (internal or private packages). |
| `check_imports` | `true` | Check newly introduced source imports in addition to manifest declarations. Set false for private-only ecosystems. |
| `pypi_url` | `https://pypi.org/simple/` | PyPI simple index base. Point at a mirror in air-gapped CI. |
| `npm_url` | `https://registry.npmjs.org/` | npm registry base. |
| `maven_url` | `https://repo1.maven.org/maven2/` | Maven repository base for declared coordinates. |
| `maven_search_url` | `https://search.maven.org/solrsearch/select` | Maven class-search endpoint for new Java imports. A non-200 or malformed result is unverified. |
| `maven_search_timeout_seconds` | `20` | Per-request Java class-search timeout, separate because Maven's class index can be slower than registry metadata. |
| `timeout_seconds` | `5` | Per-request timeout for package metadata registries. |
| `max_parallel` | `8` | Maximum concurrent unique registry reads, from 1 to 16. |

Rules: `package-existence.unknown-package` (hard), `package-existence.unknown-import` (advisory), `package-existence.unverified` (reported, passing unless `strict`).

### `dependency` (hard)

Java and Python imports must be backed by the root `pom.xml`, a Maven module `pom.xml` between the file and the root, or a Python manifest (`requirements*.txt` / `.in`, `constraints*.txt`, a `requirements/` folder, `pyproject.toml`, a lockfile, conda `environment*.yml`, `setup.cfg`, or `setup.py`). Python standard library and first-party packages are allowed automatically, including every non-hidden top-level folder and a folder of Python files that has no `__init__.py`.

| Key | Default | Meaning |
|---|---|---|
| `whitelist` | empty | Additional allowed import prefixes. |

### `security` (hard, default on)

Secret patterns on added lines. On and blocking with no config file; off when a config file omits it (see [which gates run by default](#default-gates)).

| Key | Default | Meaning |
|---|---|---|
| `entropy_threshold` | `4.5` | Minimum Shannon entropy (bits per character) for keyword-bound password or secret values. |
| `disabled_rules` | empty | Rule suffixes to skip, for example `high-entropy-secret`. |
| `allow_patterns` | empty | Regexes. Lines matching any pattern are ignored (test fixtures, documented examples). |
| `extra_patterns` | empty | Map of `name: regex`. Each match reports rule `security.<name>`. |

Built-in rules: `security.aws-key`, `security.github-token`, `security.slack-token`, `security.private-key`, `security.stripe-live`, `security.npm-token`, `security.google-api-key`, `security.openai-key`, `security.anthropic-key`, `security.sendgrid-key`, `security.assigned-secret`, `security.high-entropy-secret`. `security.private-key` matches only when key data follows the `BEGIN ... PRIVATE KEY` header. A header constant alone is not a finding.

### `design` (hard)

Project rules from `rules_path`.

| Key | Default | Meaning |
|---|---|---|
| `rules_path` | `.aiv/design-rules.yaml` | Rule file. |
| `file_extensions` / `languages` | built-in list | Files to scan. |

Rule file:

```yaml
constraints:
  - id: no-system-exit
    keywords: []                      # when non-empty, the rule applies only to files containing one
    forbidden_calls: [System.exit]    # a match on an added line fails
    required_calls: []                # all must be present when the rule applies
```

Rules: `design.forbidden.<constraint-id>`, `design.required.<constraint-id>`.

### `duplication` (advisory)

| Key | Default | Meaning |
|---|---|---|
| `min_lines` | `6` | Consecutive significant added lines that must match existing code. |
| `max_files` | `5000` | Workspace files scanned. |
| `max_file_bytes` | `524288` | Larger files are skipped. |
| `include_tests` | `false` | Also probe changed test files. |
| `file_extensions` / `languages` | built-in list | Files to scan. |

Rules: `duplication.clone`.

### `density` (advisory recommended)

| Key | Default | Meaning |
|---|---|---|
| `ldr_threshold` | `0.25` | Minimum logic density ratio. Java only. |
| `entropy_threshold` | `4.0` | Minimum character entropy. |
| `entropy_min_bytes` | `300` | Files smaller than this skip the entropy check. |
| `refactor_net_loc_threshold` | `-50` | Files whose net line change is at or below this value are exempt. |
| `trusted_authors` | empty | Author emails exempt when the head commit has a good signature. |
| `file_extensions` / `languages` | built-in list | Files to scan. |

Rules: `density.ldr`, `density.entropy`.

### `cohesion` (advisory recommended)

| Key | Default | Meaning |
|---|---|---|
| `max_areas` | `3` | Maximum distinct directory areas touched. |
| `area_depth` | `2` | Path depth that defines an area. |
| `max_files` | `0` | Maximum changed files; `0` disables. |

Rules: `cohesion.areas`, `cohesion.files`.

### `doc-integrity` (opt-in)

| Key | Default | Meaning |
|---|---|---|
| `rules_path` | `.aiv/doc-rules.yaml` | Rule file with `doc_constraints` and `canonical_commands`. |
| `auto` | `false` | Run only when the diff touches documentation. `--include-doc-checks` forces the gate on. |

### `pr-metadata` (opt-in)

Reads the PR title, body and author from `AIV_PR_TITLE`, `AIV_PR_BODY` and `AIV_PR_AUTHOR`. The composite action exports all three.

| Key | Default | Meaning |
|---|---|---|
| `min_title_words` | `2` | Titles with fewer words fail. |
| `require_disclosure` | `false` | Require a Gen-AI disclosure marker in the body. |
| `allow_area_prefixes` | `false` | Accept capitalized area labels such as `Build:` or `Core, Spark:`. Lowercase conventional prefixes such as `feat:` are still flagged. |
| `exempt_authors` | `["*[bot]", "dependabot", "renovate", "github-actions"]` | PR authors whose title and body are not checked. Case-insensitive; a leading `*` matches any prefix. An empty list checks every author. Other gates still check the diff. |

### `license-header` (opt-in)

Added source files must carry a license header.

| Key | Default | Meaning |
|---|---|---|
| `header_markers` | Apache 2.0 text or SPDX `Apache-2.0` | Case-insensitive strings; any one in the first 4 KB satisfies the check. Replaces the default list. |
| `generated_markers` | `generated by`, `do not edit`, `@generated` | Files whose head contains one are skipped. |
| `file_extensions` / `languages` | built-in source list | Files that must carry a header. |
| `exclude_paths` | empty | Globs never checked. |

Rules: `license-header.missing`.

### `external` (opt-in)

Runs analyzers the project already trusts and folds their SARIF results into the AIV verdict. AIV does not re-implement them; it runs the command, reads SARIF, and reports each result under the same trust boundary as the built-in gates (base-ref config, no silent skips). The gate only runs when `enabled: true` and at least one `tools:` entry exists.

```yaml
- id: external
  enabled: true
  severity: warn
  config:
    tools:
      - id: ruff-airflow
        command: ["ruff", "check", "--select", "AIR", "--output-format", "sarif", "--exit-zero", "{files}"]
        sarif: stdout
        severity: warn
        min_level: warning
        changed_files_only: true
        file_extensions: [.py]
        timeout_seconds: 120
        on_missing: skip
```

Per-tool keys:

| Key | Default | Meaning |
|---|---|---|
| `id` | required | Short name; becomes part of every rule id. |
| `command` | required | Argument list. `{files}` expands to the changed files that match `file_extensions`. If it is present and no file matches, the tool is not run. |
| `sarif` | `stdout` | Where the SARIF is: `stdout` or a path (relative to the workspace) that the tool writes. |
| `severity` | `fail` | `warn` makes the tool advisory; anything else blocks. |
| `min_level` | `warning` | Drop SARIF results below `none`, `note`, `warning` or `error`. |
| `changed_files_only` | `true` | Drop results whose file is not in the diff. |
| `file_extensions` / `languages` | all changed files | Which changed files are passed to `{files}`. |
| `timeout_seconds` | `120` | Kill the tool after this long. |
| `on_missing` | `skip` | `skip` records the tool as `SKIPPED` in the summary when the binary is missing or times out; `fail` turns that into a blocking finding. |

Rules: `external.<tool-id>.<sarif-rule-id>` for each result; `external.<tool-id>.missing`, `.timeout` (only with `on_missing: fail`); `external.<tool-id>.no-output` and `.bad-output` always block, because a tool that ran but produced no SARIF is not evidence.

### `rules` (opt-in, generic rule engine)

AIV ships no framework-specific gate. Framework knowledge lives in rule packs (YAML shipped inside the jar under `rulepacks/<name>.yaml`) and in your own rule documents. The engine is the same for every pack and every language: it works on added lines of the files a rule selects, and it understands Python indentation bodies as well as brace bodies (Java, Kotlin, Go, JavaScript, TypeScript, C#).

```yaml
- id: rules
  enabled: true
  severity: warn
  config:
    packs: [airflow]                    # shipped packs
    rules_files: [".aiv/rules/*.yaml"]  # your rule documents (globs, relative to the workspace, read from the base ref)
    rules: []                           # inline rules, same schema as a document's rules list
    params:                             # override any pack or document param
      known_conn_ids: [aws_default, google_cloud_default]
    disabled_rules: [airflow.missing-catchup]
```

| Gate key | Default | Meaning |
|---|---|---|
| `packs` | empty | Shipped packs to load. Unknown names fail the run with exit 2. |
| `rules_files` | empty | Globs or paths of rule documents. A plain path that does not exist, or a glob that matches nothing, is skipped. An unreadable file or a workspace that cannot be scanned fails the run. |
| `rules` | empty | Inline rules. |
| `params` | empty | Values for `${name}` references in packs and documents. A list param replaces the pack default. |
| `disabled_rules` | empty | Rule ids to drop (`airflow.missing-catchup` or `rules.airflow.missing-catchup`). |

A rule document:

```yaml
name: team            # optional; pack rules get ids rules.<name>.<id>, documents without a name get rules.<id>
params:               # defaults for ${...} references
  banned_hosts: [internal.example.com]
defaults:             # merged into every rule unless the rule sets the key
  paths: ["**/*.py"]
  file_filter: "^\\s*(from|import)\\s+airflow"   # regex the whole file must match before any rule runs
rules:
  - id: no-print
    kind: pattern
    pattern: "\\bprint\\("
    severity: warn
    message: "print() in production code"
```

Rule keys (all kinds): `id`, `kind` (`pattern`, `call`, `hollow-function`; default `pattern`), `paths` (globs; `**` crosses directories), `file_filter` (regex on the file content), `added_lines_only` (default `true`; `false` scans the whole file), `message` (may use `{value}`), `severity` (`warn` makes that rule advisory even when the gate blocks).

| Kind | Keys | Fires when |
|---|---|---|
| `pattern` | `pattern`; optional `capture_group`, `capture_matches`, `allowed` or `allowed_param`, `skip_when_allowed_empty` (default `true`) | The regex matches a line. With a capture, the captured value must also match `capture_matches`, or must be absent from the allowlist. |
| `call` | `call` (callee regex; the engine appends `\s*\(` and reads the whole balanced call, across lines); `if_arg`, `require_arg`, or `capture` + `capture_matches` / `allowed` | `require_arg` is not passed as a keyword (optionally only when `if_arg` is), or the captured value matches / is not allowed. |
| `hollow-function` | `function` (name regex) | The function body is only `pass`, `return`, `...`, `raise NotImplementedError`, `throw new UnsupportedOperationException(...)`, `panic(...)`, or comments. |

`${name}` in any string is replaced by the param. A list param becomes a quoted alternation `(?:a|b)`; `${name|raw}` joins the items as regex fragments; an empty list becomes `(?!)`, which matches nothing.

Shipped pack `airflow` (rule ids `rules.airflow.*`): `start-date-now`, `missing-catchup`, `example-dag-id`, `sensor-no-timeout`, `hollow-execute`, `placeholder-task`, `removed-import`, `unknown-conn-id`. Params: `example_dag_id_pattern` (`^(example|test|my|sample|demo)_`), `known_conn_ids` (empty; the rule is silent until filled), `placeholder_commands` (regex list), `removed_imports` (Airflow 3 removed paths). The pack source is `aiv-plugin-rules/src/main/resources/rulepacks/airflow.yaml`; copy it into `.aiv/rules/` to fork it.

### `jev` (opt-in, advisory only, model-assisted)

The one gate that calls a model, and the only gate that can never block: whatever severity is configured, its outcome is pass or advisory. It sends the diff, the changed file list and the PR title/body to a System One decision model and asks the yes/no questions you configure. Each answer is a calibrated probability that is written into the receipt as `jev.<check-id>` when it reaches `report_at`. Hosts: TypeSafe (`https://api.typesafe.ai`, `TYPESAFE_API_KEY`), any gateway speaking the same `POST /v1/systemone` API, or a local Ollama server with a decision model (`api_key_env: ""`). Cost is the host's; TypeSafe lists $0.042 per million input tokens with output free (September 2026). Nothing runs when the key is missing; the receipt then says `SKIPPED jev: ... not set`.

```yaml
- id: jev
  enabled: true
  config:
    base_url: https://api.typesafe.ai
    api_key_env: TYPESAFE_API_KEY
    model: jev-latest
    report_at: 0.75
    max_diff_chars: 60000
    timeout_seconds: 30
    checks:
      description-mismatch: "Does `diff` change behaviour that `pr_title` and `pr_body` do not mention?"
      tests-only-call:
        question: "Do the tests added in `diff` call the new code without checking its result?"
        yes: "At least one added test has no meaningful expectation about the outcome"
        no: "Every added test checks a result, an exception or a side effect"
```

| Key | Default | Meaning |
|---|---|---|
| `base_url` | `https://api.typesafe.ai` | Host; `/v1/systemone` is appended. |
| `api_key_env` | `TYPESAFE_API_KEY` | Environment variable holding the bearer token. Empty string: send no token (local Ollama). |
| `model` | `jev-latest` | Model id in the host's format. |
| `report_at` | `0.75` | P(yes) at or above this becomes a finding. Everything below is still printed in the gate summary. |
| `max_diff_chars` | `60000` | The diff is cut here before sending; the cut is marked in the text. |
| `timeout_seconds` | `30` | Per request. |
| `checks` | required | Map of check id to question (string) or `{question, yes, no}`. At most 64. |

Rules: `jev.<check-id>`. Failure modes (missing key, HTTP error, non-JSON response, timeout) are reported as `SKIPPED jev: <reason>` and never hidden.

The same adapter has a second, narrower mode for filtering AIV's own visible advisory findings. Set `adjudicate: true` in the `jev` config; the gate itself may remain disabled. The model receives one finding per request: rule id, AIV message and nearby source lines. It never receives the PR title, body or comments in this mode. A probability maps to the closed labels `LIKELY_REAL`, `LIKELY_NOISE` or `UNSURE`. Likely noise is omitted from the short ticket but remains in JSON/SARIF; no model answer can change CI status or hide a hard finding.

| Adjudication key | Default | Meaning |
|---|---|---|
| `adjudicate` | `false` | Enable advisory-finding adjudication. |
| `hide_rules` | empty | Rule ids or families (`security.assigned-secret`, `test-adequacy.*`) for which P(real) below `noise_at` may become `LIKELY_NOISE`. Empty means the model can advise but cannot hide anything. |
| `noise_at` | `0.20` | P(real) at or below this is likely noise only when the rule is in `hide_rules`; otherwise `UNSURE`. |
| `real_at` | `0.70` | P(real) at or above this is likely real. |
| `context_lines` | `10` | Source lines before and after the finding. |
| `max_parallel` | `4` | Bounded concurrent requests, from 1 to 8. |
| `total_timeout_seconds` | `60` | One deadline for all findings, from 1 to 300 seconds. Per-call timeout is capped by this value. |

At most 20 advisory findings are sent per run. Missing keys, malformed answers, request failures and total-deadline cancellations become `UNSURE` and leave deterministic visibility unchanged.

### `review-routing` (opt-in, advisory)

Deterministic review tier from paths, lines, and files. The gate never fails CI. Enable it when a maintainer wants a review-cost label. `--label-review-tier` publishes that tier. Keys and defaults are in [`aiv-plugin-review-routing/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-review-routing/README.md).

### `deadcode` (opt-in, advisory)

Commented-out code added by the change. Default `min_lines` is 3. See [`aiv-plugin-deadcode/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-deadcode/README.md).

### `build-smell` (opt-in, advisory)

Hardcoded developer paths, non-allowlisted URLs, and unpinned `FROM` images on added build-file lines. `build-smell.ci-weakened` flags CI lines that hide failures (`|| true`, `continue-on-error: true`, `allow_failure: true`, `set +e`), test skips (`-DskipTests`, `<testFailureIgnore>true<`, Gradle `-x test`), test commands removed from a CI file, and deleted CI files. See [`aiv-plugin-buildsmell/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-buildsmell/README.md).

### `tangled-change` (opt-in, advisory)

Flags a change whose file categories exceed `max_categories` (default 3). See [`aiv-plugin-tangled/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-tangled/README.md).

### `review-effort` (opt-in, advisory)

Emits one band: `fast-track`, `standard`, or `high-effort`. Defaults: `high_lines` 400, `high_files` 20, `small_lines` 20, `small_files` 3. In-memory diffs with no line totals count lines in file content. See [`aiv-plugin-revieweffort/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-revieweffort/README.md).

### `change-category` (opt-in, advisory)

One category from `AIV_PR_TITLE` / `pr_title`, otherwise from file composition. `review_categories` marks the category worth review or deprioritised and never closes the change. See [`aiv-plugin-change-category/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-change-category/README.md).

### `change-policy` (opt-in)

Declarative pull-request shape policies over deterministic facts. Default pack is `oss-maintainer`. That pack stays advisory except `mega-diff`. New signals stay `warn` until a repository measures them on its own merged history.

| Key | Default | Meaning |
|---|---|---|
| `pack` | `oss-maintainer` | Built-in pack: `oss-maintainer`, `airflow`, `strict-agent`, or `none`. |
| `template.required_sections` | empty | Headings the description must contain. The `oss-maintainer` preset asks for `Why` and `How was this tested`. |
| `emit_facts` | `false` | Write the fact map as a `change-policy.facts` note. |

Facts added for review cost: `code.public_api_added` and `claims.verification_mentioned`. Policies `public-surface-small-intent` and `missing-verification-note` are advisory. A verification note is not a mutation check. Public surface ranks cost and does not decide whether the change is worth keeping. `external-unlinked-source-change` warns when an external change of 200 or more source lines has no linked issue. A linked issue is not treated as proof the issue was accepted. Full pack and fact list: [`aiv-plugin-change-policy/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-plugin-change-policy/README.md).

---

## 5. Inline suppressions

| Directive | Effect |
|---|---|
| `// aiv-disable-next-line [rule]` | Suppress findings on the next line. |
| `code(); // aiv-disable-line [rule]` | Suppress findings on the same line. |
| `// aiv-disable <rule>` | File-level suppression. **The rule id is mandatory**; a bare directive or `*` suppresses nothing. |

Rule values accept an exact id (`invariant.placeholder`) or a family (`security.*`). `#`, `--` and `/* */` comment styles work as well.

---

## 6. CLI

```text
java -jar aiv-cli.jar [doctor] [options]
java -jar aiv-cli.jar init --workspace . [--preset minimal|java-ci|agent-paste-strict|asf|airflow|oss-maintainer] [--workflow]
java -jar aiv-cli.jar triage snapshot|replay|readiness|apply ...   (see TRIAGE-REPLAY.md)
java -jar aiv-cli.jar explain <gate-or-rule-id>
java -jar aiv-cli.jar audit verify <log> [--expect-head <sha256>]
java -jar aiv-cli.jar report --audit-log <log> [--out report.html] [--labels labels.csv] [--export-jsonl dir] [--expect-head <sha256>] [--min-labeled N] [--minutes-per-round M]
java -jar aiv-cli.jar proposal check|scan ...      (see EVIDENCE-AND-PROPOSALS.md)
java -jar aiv-cli.jar --version
```

| Option | Meaning |
|---|---|
| `--workspace <dir>` | Repository root. Default: current directory. |
| `--diff <base-ref>` | Base ref. Default `origin/main`. |
| `--head <ref>` | Head ref. Default `HEAD`. |
| `--diff-json <file>` | Evaluate an in-memory diff instead of Git. |
| `--config-from-workspace` | Read config from the working tree instead of the base ref. |
| `--baseline <file>` | Baseline suppressions. |
| `--include-doc-checks` | Force the doc-integrity gate on. |
| `--fix` | Rewrite conflict markers and elision lines before evaluating. |
| `--output-json <file>` | Write the JSON report (`schema_version: 3`). `fully_checked` and `not_checked` list files a gate left unverified and checks it skipped. `base_sha`, `head_sha`, `policy_digest` and `evidence_digest` bind the report to the run, and every finding has a stable `finding_id` for `aiv fp record --report`. |
| `--output-sarif <file>` | Write SARIF 2.1.0. Run properties `fullyChecked`, `notCheckedCount` and `notCheckedSummary` carry the same. |
| `--output-fix-brief <file>` | Write a Markdown brief of the findings for the author or a coding agent. |
| `--publish-github-checks` | Post a GitHub Check with annotations. |
| `--publish-pr-comments` | Post one review comment per finding with a fixed hint. |
| `--label-deterministic-findings [name]` | Apply or remove the deterministic findings label. Default name `aiv:findings`. Legacy alias: `--label-ai-slop`. |
| `--comment-deterministic-findings` | Create, update or delete the deterministic findings comment: a short summary first (verdict, counts per gate, what was not checked, next step), then a "Fix first" list of hard rules before advisory ones, then the findings table collapsed below. The list is omitted when the run has a single finding. Legacy alias: `--comment-ai-slop`. |
| `--label-pr-on-advisory [name]` | Apply or remove the advisory label. |
| `--warnings-exit-code <n>` | Exit with `n` when the run passed with notices. |
| `--quiet` | Suppress the human-readable report. |
| `--audit-log <file>` | Append this run to a hash-chained audit log and print the `[AUDIT]` anchor line (also added to the JSON report notices and the PR comment). |
| `doctor` / `--doctor` | Informational run, always exits 0. |
| `triage snapshot` | Read-only GitHub capture of `aiv-triage-snapshot/1`. Needs `GITHUB_TOKEN` or `--token-env`. |
| `triage replay` | Offline policy replay. No GitHub writes. |
| `triage readiness` | Map a gate JSON report to `aiv:review-ready`, `aiv:review-ready-with-gaps` (no findings, but something was not checked) or a needs-* label. Local only. |
| `triage apply --approve-labels` | Apply only label proposals from a replay result. Close and draft stay unapplied. |
| `attest` | Append a voluntary human-review record bound to an `evidence_digest`. Not an identity proof. |

**Relative paths.** Every relative path resolves against `--workspace`, not the directory the CLI was started in: `--diff-json`, `--baseline`, `--audit-log` (and `AIV_AUDIT_LOG`), `--output-json`, `--output-sarif` and `--output-fix-brief`. `java -jar aiv-cli.jar --workspace repo --output-json aiv-report.json` writes `repo/aiv-report.json`. Releases up to 3.0.4 resolved the three output options against the current directory; pass an absolute path to write a report outside the repository.

Exit codes: `0` pass, `1` a blocking gate failed, `2` invalid arguments or configuration (including an audit log that cannot be written), `3` Git failure. `audit verify` exits `0` intact, `1` tampered or anchor mismatch, `2` usage. `report` exits `0` when the chain verifies and `1` when it does not (the report is still written and says where the chain breaks). Command contracts for triage are in [TRIAGE-REPLAY.md](TRIAGE-REPLAY.md).

Every run also reports, as notices, what a reviewer would otherwise not see: `[CONFIG-CHANGE]` (the change edits `.aiv/`), `[SKIP-IGNORED]` (every `/aiv skip` attempt; skip is never honored) and `[SUPPRESSED]` (findings removed by a baseline or inline `aiv-disable`, with the rule ids). With an audit log these become the `overrides` field of the record.

---

## 7. Environment variables

| Variable | Used by |
|---|---|
| `GITHUB_TOKEN`, `GITHUB_REPOSITORY` | Checks, labels, comments. The composite action exports the token. |
| `AIV_GITHUB_PR_NUMBER` or `GITHUB_EVENT_PATH` | PR number resolution. |
| `GITHUB_SHA` or `AIV_GITHUB_HEAD_SHA` | Review comments and checks. |
| `AIV_PR_TITLE`, `AIV_PR_BODY`, `AIV_PR_TEMPLATE`, `AIV_PR_AUTHOR` | `pr-metadata` gate. |
| `AIV_LABEL_DETERMINISTIC_FINDINGS=true`, `AIV_DETERMINISTIC_FINDINGS_LABEL` | Enable and name the deterministic label without CLI flags. Legacy aliases: `AIV_LABEL_AI_SLOP`, `AIV_AI_SLOP_LABEL`. |
| `AIV_COMMENT_DETERMINISTIC_FINDINGS=true` | Enable the deterministic comment without CLI flags. Legacy alias: `AIV_COMMENT_AI_SLOP`. |
| `AIV_LABEL_REVIEW_TIER=true` | Review-tier label. |
| `AIV_LABEL_PR_ON_ADVISORY=true`, `AIV_PR_ADVISORY_LABEL` | Advisory label. |
| `AIV_AUDIT_LOG` | Audit log path. Wins over the `audit_log` key; `--audit-log` wins over both. |
| `AIV_MAX_SECONDS` | Wall-clock budget for gates and optional adjudication in seconds; overrides global `max_seconds`. `0` disables the budget. |
| `AIV_PR_FACTS` | Queue-facts JSON path; CLI `--pr-facts` or global `pr_facts` can supply it instead. |
| `AIV_PR_FACTS_HEAD_SHA` | Pull-request head commit used to bind queue facts. The GitHub Action sets it from `github.event.pull_request.head.sha`. Facts bound to the current `GITHUB_SHA` are also accepted for compatibility. An explicit `AIV_GITHUB_HEAD_SHA` takes precedence. Without either override, AIV uses `GITHUB_SHA` or the diff head. |
| `AIV_GIT_CAPTURE_MAX_BYTES` | Git unified-diff capture cap, default 64 MiB and maximum 1 GiB. The JVM property `aiv.git.capture.max.bytes` wins. |
| `TYPESAFE_API_KEY` (or the name in `jev.api_key_env`) | `jev` gate only. |
| `AIV_GITHUB_API_BASE`, `AIV_GITHUB_PR_COMMENTS_API_BASE`, `AIV_GITHUB_FINDINGS_API_BASE` | API base overrides for GitHub Enterprise or proxies. |

GitHub permissions: labels and comments need `pull-requests: write`; checks need `checks: write`. The ticket is also written to `GITHUB_STEP_SUMMARY`, which needs no token. On a fork pull request, GitHub's exact HTTP 403 `Resource not accessible by integration` response skips publication and leaves the gate verdict unchanged; any other 403 remains a configuration error.

---

## 8. Complete example

```yaml
schema_version: 1
fail_fast: false
exclude_paths: ["**/generated/**", "docs/**"]

deterministic_findings_pr_label: aiv:findings
deterministic_findings_pr_comment: true
deterministic_findings_label_gates: [invariant, security, package-existence, test-adequacy]

gates:
  - id: syntax
    enabled: true
  - id: invariant
    enabled: true
    config:
      placeholder_words: [TBD, FIXME, XXX, HACK]
      extra_artifact_patterns: ["TODO: implement actual logic"]
  - id: test-adequacy
    enabled: true
  - id: package-existence
    enabled: true
    config:
      allow: [internal-sdk]
  - id: security
    enabled: true
    config:
      allow_patterns: ["tests/fixtures/"]
      extra_patterns:
        internal-token: "\\bINT-[A-Z0-9]{24}\\b"
  - id: dependency
    enabled: true
  - id: design
    enabled: true
    config:
      rules_path: .aiv/design-rules.yaml
  - id: duplication
    enabled: true
    severity: warn
  - id: density
    enabled: true
    severity: warn
  - id: cohesion
    enabled: true
    severity: warn
    config:
      max_areas: 4
  - id: pr-metadata
    enabled: true
    severity: warn
    config:
      require_disclosure: true
  - id: license-header
    enabled: false
  - id: doc-integrity
    enabled: false
```
