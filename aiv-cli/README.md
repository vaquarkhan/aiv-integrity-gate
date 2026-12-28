# Module: `aiv-cli`

`aiv-cli` is the runnable product distribution. It assembles every built-in gate and adapter into one shaded jar, establishes the trusted policy boundary, exposes human and machine interfaces, and wires audit, reports, proposals, and GitHub publication.

## Build

```bash
mvn -pl aiv-cli -am clean package
java -jar aiv-cli/target/aiv-cli-<version>.jar --version
```

The source branch can contain capabilities that are not released yet. The current release on Maven Central is 3.0.5 (`io.github.vaquarkhan:aiv-cli:3.0.5`).

## Commands

| Command | Purpose |
|---------|---------|
| default gate run | evaluate a Git diff and publish a human report |
| `doctor` | report/tune without CI-blocking exit |
| `verify` | strict JSON request in, one JSON verdict out |
| `init` | write starter config/preset |
| `explain <gate>` | offline gate help |
| `audit verify` | verify hash-chain integrity and optional external head |
| `report` | generate HTML evidence report and JSONL exports |
| `proposal check|scan` | evaluate template-driven improvement proposals |
| `triage snapshot` | read-only GitHub capture of `aiv-triage-snapshot/1` |
| `triage replay` | offline policy replay; no GitHub writes |
| `triage readiness` | local labels from a gate JSON report |
| `triage apply` | apply approved label proposals only; never close or draft |
| `attest` | append a voluntary human-review record bound to an evidence digest |
| `fp record` | record a reviewer verdict (`fp` or `tp`) on one finding of a JSON report, for `report --false-positive-log` calibration |

```bash
java -jar aiv-cli.jar triage snapshot --repo owner/name --output triage-snapshot.json
java -jar aiv-cli.jar triage replay --input triage-snapshot.json --policy presets/triage/oss-maintainer.yaml \
  --output-json triage-result.json --output-markdown triage-result.md
java -jar aiv-cli.jar triage readiness --input aiv-report.json --output-json readiness.json
java -jar aiv-cli.jar triage apply --input triage-result.json --repo owner/name --approve-labels
java -jar aiv-cli.jar attest --audit-log aiv.log --evidence-digest sha256:... --statement "A human reviewed this change"
java -jar aiv-cli.jar fp record --report aiv-report.json --finding-id f-3c9a1e0b7d2f4a61 --verdict fp --reason "generated code"
java -jar aiv-cli.jar report --audit-log aiv.log --false-positive-log .aiv/false-positives.jsonl --min-labeled 20 --minutes-per-round 15
```

`aiv report` prints a `value:` line and writes a "Value over this period" table. `--minutes-per-round` is optional; without it the report does not estimate review minutes.

Snapshot is read-only. Replay is offline. Readiness writes local labels from a gate JSON report. Apply requires `--approve-labels` and writes only label actions. Attest is a tamper-evident review record, not an identity proof. `fp record --report` records a verdict only for a finding the report contains, bound to its evidence digest, policy digest and head commit, and never changes a gate verdict; see [Recording verdicts from a report](../docs/EVIDENCE-AND-PROPOSALS.md#recording-verdicts-from-a-report). See [TRIAGE-REPLAY.md](../docs/TRIAGE-REPLAY.md) and [AGENTS.md](../AGENTS.md).

## Normal gate run

```bash
java -jar aiv-cli.jar \
  --workspace . \
  --diff origin/main \
  --head HEAD \
  --require-trusted-config \
  --output-json aiv-report.json \
  --output-sarif aiv-results.sarif
```

### Important options

| Option | Behavior |
|--------|----------|
| `--workspace PATH` | source repository root |
| `--diff REF` / `--head REF` | diff endpoints |
| `--diff-json FILE` | strict in-memory diff, no Git required |
| `--config-from-workspace` | explicit opt-out from base-ref config |
| `--require-trusted-config` | fail closed on missing base config or any `.aiv` drift |
| `--audit-log FILE` | append a tamper-evident gate-run record |
| `--baseline FILE` | operator-selected baseline, copied into the frozen snapshot |
| `--include-doc-checks` | force doc-integrity on |
| `--fix` | remove only known merge/elision artifacts, then re-evaluate |
| `--quiet` | suppress human report |
| `--output-json` / `--output-sarif` | machine reports |
| `--publish-github-checks` | publish Check annotations |
| `--publish-pr-comments` | publish inline review comments |
| `--label-pr-on-advisory` | manage advisory label |
| `--label-deterministic-findings` / `--comment-deterministic-findings` | opt-in selected deterministic-findings publication; legacy AI-SLOP flags remain aliases in v1 |
| `--warnings-exit-code N` | map passing run with notices to N |

Unknown options and missing values return exit 2. This is security-relevant because a misspelled trust flag cannot be ignored.

## Immutable policy flow

Every run resolves configuration once. If base-ref policy is available, the CLI materializes regular `.aiv` blobs directly from that commit into a private temporary snapshot. Workspace/fallback runs copy `.aiv` once. Symlinks, escapes, and configured policy references outside `.aiv/` are rejected. Design rules, generic rules, and baselines all consume this snapshot. It is deleted after gate evaluation.

`--require-trusted-config` additionally requires the complete live `.aiv` tree, including ignored files, to match the trusted commit and enables blocking `policy-integrity.changed` evidence.

## `aiv verify`

`verify` is the agent/MCP boundary. Stdout contains one JSON object; logs go to stderr.

```bash
printf '%s' '{"artifact":{"files":[{"path":"A.java","changeType":"MODIFIED","content":"class A {}"}]}}' |
  java -jar aiv-cli.jar verify --workspace .
```

Schema v2 includes:

- `verdict`, `blocking`, `passed`, `advisory`, gates/findings/notices,
- `evidence_digest` binding request bytes + canonical config + frozen sidecars + policy commit,
- `policy` source/ref/commit/fallback/digest,
- `reproducible_local` and `external_inputs`,
- optional `audit.record_hash`.

Use `--policy-ref origin/main --require-trusted-policy` for fail-closed agent calls. `verify --capabilities` is the positive handshake used by the composite Action.

## Reports and exit codes

| Exit | Meaning |
|------|---------|
| 0 | blocking gates passed; doctor also returns 0 |
| 1 | a blocking gate failed |
| 2 | invalid argument/config/input/report/integration error |
| 3 | Git provider failure |

JSON report schema v3 preserves hard/advisory flags and a unique `result_key`. SARIF maps blockers to `error`, advisory failures to `warning`, and pass-with-unverified evidence to `note`. `aiv triage readiness` reads that JSON report.

A pass does not mean every file was checked. `fully_checked` is `false` when a gate left files unverified or skipped a check, and `not_checked` lists each one (`gate`, `rule_id`, `file` or `null`, `reason`). SARIF carries the same as `runs[].properties.fullyChecked`, `notCheckedCount` and `notCheckedSummary`. The terminal report, the GitHub Check title and the fix brief name them too.

## GitHub publication

Publication configuration is taken from the same resolved trusted config as the verdict. The PR cannot change which rules are labeled/commented. Environment inputs include `GITHUB_TOKEN`, `GITHUB_REPOSITORY`, `GITHUB_SHA`, PR number, title, and body.

## Adding a command or gate

For a command, keep parsing strict, machine stdout clean, and errors mapped to documented exits. Add command tests through `Main.run`. For a gate, create a plugin module, register ServiceLoader, add it to the shaded dependencies, default-off set if needed, explain resource, config docs, and tests.

## Additional behavior in the current source

- `--max-seconds <n>` sets the wall-clock budget shared by all gates. The default is 600 seconds; `0` disables the budget.
- `--pr-facts <file>` reads likely duplicates and the author's open-PR count from a local JSON file. These facts can route a pull request to triage and never block.
- `--label-review-disposition` publishes the review disposition as a GitHub label.

See [developer configuration](../docs/DEVELOPER-CONFIGURATION.md) for the corresponding configuration keys and environment variables.

## Tests

- `MainTest`: all command/flag/composition/publication/trust paths.
- `VerifyCommandTest`: strict request contract, policy digest/snapshot, capabilities, audit.
- `JsonReportWriterTest`, `SarifReportWriterTest`.
- `EvidenceCommandsTest`, `InitCommandTest`, `ExplainCommandTest`, config-provider tests.
- `TriageCommandTest`, `TriageSnapshotCommandTest`, `TriageLiveCommandsTest`.

```bash
mvn -pl aiv-cli -am verify
```

The module requires complete line coverage. Build the shaded jar with `clean package` after resource changes to avoid stale embedded presets/help.

## Module interactions

Depends on `aiv-core`, both adapters, every gate plugin, `aiv-audit`, `aiv-report`, and `aiv-proposal`. It is the composition root; plugin modules do not depend back on it.
