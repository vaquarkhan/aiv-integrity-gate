# AIV Integrity Gate

<p align="center">
  <img src="docs/images/funnel-100-result.png" alt="AIV frozen 100-PR result: deterministic review routing, bounded advisory evidence, and rule-scoped JEV" width="960" />
</p>

<p align="center">
  <a href="https://github.com/vaquarkhan/aiv-integrity-gate/actions/workflows/aiv.yml"><img src="https://img.shields.io/github/actions/workflow/status/vaquarkhan/aiv-integrity-gate/aiv.yml?label=CI&style=flat-square" alt="CI status" /></a>
  <a href="https://central.sonatype.com/artifact/io.github.vaquarkhan/aiv-cli/3.0.7"><img src="https://img.shields.io/badge/Maven%20Central-3.0.7-blue?style=flat-square" alt="Maven Central 3.0.7" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg?style=flat-square" alt="Apache 2.0" /></a>
  <a href="https://vaquarkhan.github.io/aiv-integrity-gate/"><img src="https://img.shields.io/badge/Docs-GitHub%20Pages-0F766E?style=flat-square" alt="Docs" /></a>
</p>

<p align="center"><b>Filter objective defects before human review, then route the remaining work.</b><br/>
<em>Deterministic truth first. Rule-scoped AI evidence second. Human merge always.</em></p>

<p align="center">Evidence-based PR integrity and triage policy automation: block objective diff defects, replay maintainer policy against PR history, and propose only the actions a team can audit.</p>

> **Release channels:** Maven Central coordinate `io.github.vaquarkhan:aiv-cli`. The latest published release is **3.0.7**, which includes review dispositions, the run budget, embedded SWC parsing, and the pull-request fact, adjudication-budget, and parser-error fixes. Resolve the current `<release>` from [Maven metadata](https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/maven-metadata.xml), then record the resolved version and checksum. The GitHub release asset is the fallback for `cli-jar-path` / `cli-jar-url`.

<p align="center"><img src="docs/images/aiv-end-to-end-v7.svg" alt="AIV end to end: pull request, 23 deterministic gates, one review disposition, optional rule-scoped JEV on Amazon Bedrock, and human merge authority" width="900" /></p>

<p align="center"><img src="docs/images/aiv-architecture.svg" alt="AIV architecture: one deterministic engine called from pre-commit, CI, MCP, AI-DLC, and policy engines" width="900" /></p>

**Architecture at a glance.** Every front door reaches the same core. AIV separates the source workspace from an immutable policy snapshot, then publishes one severity-aware result to terminal, JSON, SARIF, GitHub, audit, and report surfaces.

## Frozen 100-PR funnel evidence

A frozen, stratified replay covered 100 pull requests across 30 repositories. The sample included Java/JVM, Python, Node.js and TypeScript, Go, Rust, C/C++, Swift, documentation, and configuration changes. It included real human pull requests, closed-without-review outcomes, and 15 agent duplicate/replacement examples.

- 71 PRs stayed in normal review, 25 moved to deep review, 2 waited on CI, and 2 returned to the author.
- 5,759 raw advisories became 18 visible packets. One repeated finding was omitted by the ticket cap, for 99.69% ticket compression.
- The calibrated JEV policy hid 8 of 15 labelled noise findings and 0 of 3 labelled real findings. `hide_rules` remains empty by default.
- Known duplicate queue facts routed all 15 duplicate/replacement examples to `TRIAGE_POLICY`; code and shape alone routed 10 of 15 outside normal review.
- Runtime was 9.3 seconds at p50 and 31.4 seconds at p95. Eighty-seven PRs were fully checked; 13 carried explicit not-checked evidence.

These results show the funnel working in the selected sample. They do not establish universal repository behavior or measured reviewer-hour savings. Routing appeared in 9 of 15 Phase 0 repositories, below the frozen 10-of-15 cross-repository threshold. See the [benchmark](docs/benchmark/), [limits](docs/benchmark/limits.html), [public result JSON](docs/data/funnel-100-latest.json), and [93-slide evidence deck](docs/slides/).

![Frozen sample language and repository coverage](docs/images/funnel-100-language-repos.svg)

## Why teams use it

AI agents write code faster than anyone can review it. AIV sits at the point where a change is produced and returns objective, repeatable evidence before a human or a long CI matrix ever looks at it:

- **Verified dependency declarations.** Newly declared packages in supported manifests are checked against their registry; unavailable registries are reported as unverified.
- **Tests with assertion evidence.** Added test functions must contain a recognized assertion, expectation, or verification call.
- **Clean diffs.** Merge markers, elision lines (`... existing code ...`), and assistant chatter are caught on added lines.
- **Known secret patterns.** Added lines are checked for known credential formats and keyword-bound high-entropy strings before they ship. A secret in an unrecognized format can still pass.
- **It parses, where a parser is available.** Java, YAML and JSON are parsed in process. TypeScript, TSX and JSX use the embedded SWC parser. JavaScript uses `node`, and Python and Go use batched local toolchain checks when available. Other files, or a missing required toolchain, are reported as not checked rather than passed. See [aiv-plugin-syntax](aiv-plugin-syntax/README.md).
- **A tamper-evident trail.** Every verdict can append to a SHA-256 hash chain you can verify later. Keep the latest head outside the log (for example in a CI artifact) and check it with `aiv audit verify --expect-head`; without that anchor, a rewrite of the whole chain is not detectable.

**Network use.** Three gates can leave the machine: `package-existence` queries PyPI, npm or Maven (on by default; an unreachable registry is reported as unverified, which blocks only with `strict: true`), `jev` calls the configured decision model (opt-in, advisory, never blocks), and `external` runs the commands you configure. Every other gate reads only the diff and the workspace. Publishing checks, labels or comments to GitHub is an output step after the gates, not part of the verdict.

With the local deterministic profile, the same request and resolved policy produce the same verdict. Registry lookups, external tools and `jev` are inputs that can change between runs, so the guarantee holds for pinned local inputs. `aiv verify` reports the policy digest and declares when enabled gates depend on a package registry, an external tool, or the optional advisory decision model.

## AIV Triage: test PR policy before automating it

The integrity gate answers whether a single diff contains an objective defect. AIV Triage answers a
separate maintainer question: **what would our PR policy have proposed for this queue, and would we trust
it?**

`aiv triage snapshot` is a read-only GitHub capture that writes `aiv-triage-snapshot/1`. `aiv triage replay`
reads that saved snapshot and writes JSON and Markdown action proposals. Replay never reaches GitHub,
invokes a model, reads credentials, comments, labels, drafts, closes, assigns, or reruns CI. Capture also
never labels or closes a pull request. This lets a team replay an open-PR cap, stale-draft timer, CI
readiness rule, newcomer permission rule or CI-safety rule against historical data before it enables live
automation.

```bash
java -jar aiv-cli.jar triage snapshot \
  --repo owner/name \
  --output triage-snapshot.json

java -jar aiv-cli.jar triage replay \
  --input demos/triage/airflow-like-snapshot.json \
  --policy presets/triage/oss-maintainer.yaml \
  --output-json triage-result.json \
  --output-markdown triage-result.md

java -jar aiv-cli.jar triage readiness \
  --input aiv-report.json \
  --output-json readiness.json

java -jar aiv-cli.jar triage apply \
  --input triage-result.json \
  --repo owner/name \
  --approve-labels
```

Apply writes labels only. Close and draft proposals stay unapplied.

The starter policy and demonstration are in this repository. Read the full [triage replay guide](docs/TRIAGE-REPLAY.md)
and [product contract](docs/TRIAGE-PRODUCT.md) before using it with project history.

## Works with the stack you already have

One engine, many front doors. Call AIV wherever your change is produced.

| Front door | Use it for |
|------------|-----------|
| **pre-commit** | Catch issues on the developer machine, before a PR exists |
| **CI / GitHub Action** | Backstop on every pull request, with SARIF and Checks |
| **`aiv verify` (MCP / agent)** | One JSON request in, one JSON verdict out - callable from any agent, orchestrator, or MCP server |
| **AI-DLC sensor** | Deterministic evidence at an [AI-DLC](https://awslabs.github.io/aidlc-workflows/) phase boundary |
| **Policy engines (JSON)** | Any engine that reads JSON, such as OPA, can consume the `--output-json` report. No Rego policy ships with AIV and none is tested here. |

Languages: Java, Python, JavaScript, TypeScript, Go, Kotlin, Scala, Ruby, C, C++, and shell, plus YAML and JSON. Structural and policy checks apply to any path you configure.

## `aiv verify`: the agent-facing entry point

`aiv verify` reads one JSON request and writes one JSON verdict to stdout (diagnostics go to stderr), so any tool can call it the same way regardless of language.

<p align="center"><img src="docs/images/aiv-verify-flow.svg" alt="aiv verify: request JSON in, verdict JSON out" width="860" /></p>

**Machine contract.** The request is strict RFC 8259 JSON. The response binds the request, canonical config, frozen policy sidecars, and pinned policy commit into one evidence digest.

```bash
echo '{"artifact":{"files":[{"path":"src/A.java","changeType":"MODIFIED","content":"class A {}"}]}}' \
  | java -jar aiv-cli.jar verify --workspace .
```

```json
{
  "verdict": "pass",
  "gates": [ { "id": "package-existence", "passed": true, "findings": [] } ],
  "evidence_digest": "sha256:…",
  "audit": { "record_hash": "…", "log": "verify-audit.log" }
}
```

The `evidence_digest` ties the verdict to the exact inputs, and `--audit-log` appends a tamper-evident record. Full contract: [docs/MCP.md](docs/MCP.md). Contributor agents should run that check before opening a pull request; [AGENTS.md](AGENTS.md) says when to stop and hand the change to a human. After a human reviews the change, `aiv attest` can append a voluntary review record bound to the `evidence_digest`. That record is tamper-evident and is not proof of identity.

```bash
java -jar aiv-cli.jar attest \
  --audit-log aiv.log \
  --evidence-digest sha256:... \
  --statement "A human reviewed this change"
```

## AI-DLC integration

<p align="center"><img src="docs/images/aiv-aidlc-flow.svg" alt="AIV as an AI-DLC verification sensor" width="880" /></p>

**Lifecycle integration.** AI-DLC owns stage sequencing and human routing. AIV supplies file-local advisory evidence or full-request fail-closed evidence at the phase boundary.

AIV drops into [AI-DLC](https://awslabs.github.io/aidlc-workflows/) as a deterministic verification sensor. When an agent writes code during the Construction phase, the sensor runs `aiv verify` and returns the machine-checkable evidence the verifier is designed to act on. Advisory by default; promote to blocking when your team is ready.

> **About AI-DLC.** AI-DLC is an open-source project published by AWS at [github.com/awslabs/aidlc-workflows](https://github.com/awslabs/aidlc-workflows) under the MIT-0 license. AIV is a separate, independent Apache-2.0 project and is not affiliated with or endorsed by AWS. The AIV sensor plugin lives in this repository.

**What using them together helps:** AI-DLC's built-in sensors check documents, traceability, lint and types. AIV adds deterministic code-diff evidence at the Construction approval gate (conflict blocks, agent edit artifacts, unresolved imports, assertion-free tests, added secrets), and the same `.aiv` policy runs again on the pull request. Details: [docs/AIDLC.md](docs/AIDLC.md#why-this-integration-adds-value).

```bash
export AIV_JAR=/path/to/aiv-cli.jar
python3 integrations/aidlc/aiv_aidlc_sensor.py --file src/App.java
```

Install routes and the sensor manifest: [integrations/aidlc/](integrations/aidlc/) · narrative: [docs/AIDLC.md](docs/AIDLC.md).

## Quick start

You are done when a pull request runs AIV and prints a verdict.

1. **Get the CLI** - the stable release is on Maven Central:

   ```bash
   AIV_METADATA="https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/maven-metadata.xml"
   AIV_VERSION="$(curl -fsSL "$AIV_METADATA" | sed -n 's:.*<release>\(.*\)</release>.*:\1:p')"
   test -n "$AIV_VERSION"
   curl -fsSL -o aiv-cli.jar \
     "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/${AIV_VERSION}/aiv-cli-${AIV_VERSION}.jar"
   printf 'Resolved AIV %s\n' "$AIV_VERSION"
   ```

   The command resolves the latest Maven Central release at install time. Record `AIV_VERSION` and the downloaded JAR checksum in CI so later runs remain reproducible.

   For changes on `main` that are not released yet, build the jar from source:

   ```bash
   git clone https://github.com/vaquarkhan/aiv-integrity-gate.git && cd aiv-integrity-gate
   mvn -q -pl aiv-cli -am clean package
   # jar at aiv-cli/target/aiv-cli-<version>.jar
   ```

2. **Bootstrap config** - writes `.aiv/config.yaml` and starter rules from a quick language sniff:

   ```bash
   java -jar aiv-cli.jar init --workspace .
   ```

   Add `--workflow` to also write a starter `.github/workflows/aiv.yml` pinned to the CLI version (3.0.2 and later). Existing files are never overwritten.

3. **Shift left** - add the [pre-commit hook](docs/PRE-COMMIT.md) so issues never reach a PR:

   ```yaml
   repos:
     - repo: https://github.com/vaquarkhan/aiv-integrity-gate
       rev: v3.0.7
       hooks:
         - id: aiv-gate
   ```

4. **Wire CI** - follow the [hardened deployment guide](docs/DEPLOYMENT.md). Resolve the current Maven `<release>` during setup, pin the resolved CLI version and checksum in production, and use the immutable Action commit `072f4ff8587bd6916a0471e2aeafdf141c68b54c` (`v3.0.7`). To see findings before anything blocks, set `mode: shadow`; switch to `mode: gate` and require the check once the findings look right. See [GitHub quickstart](docs/GITHUB-QUICKSTART.md).

5. **Open a pull request** - see a verdict. Start with [Quick start](docs/TUTORIAL.md), then run the [complete all-gates Hello World](docs/HELLO-WORLD.md).

## What it checks

<p align="center"><img src="docs/images/aiv-gate-catalog.svg" alt="All 23 AIV gates grouped by evidence job" width="900" /></p>

**Gate catalog.** Change-integrity and behavioral gates produce the strongest objective evidence. Review-focus gates stay advisory. Governance surfaces are opt-in or advisory and all share one result contract.

Hard checks block only on objective, reproducible defects on the diff. Everything softer is advisory - a signal, surfaced but never the sole merge block. The project owns every gate, threshold, scope, and severity in `.aiv/config.yaml`.

| Check | What it proves | Mode |
|-------|----------------|------|
| **syntax** | changed files parse (Java/Python/YAML/JSON in process; JS/TS/Go via the local toolchain) | hard |
| **invariant** | no merge markers, elision lines, assistant chatter, or placeholder tests on added lines | hard |
| **test-adequacy** | added tests assert something (hard); production change with no test, tests that never mention the changed code, and weakened tests are flagged (advisory) | hard / advisory |
| **package-existence** | declared dependencies exist on PyPI, npm, or Maven Central | hard |
| **dependency** | imports are backed by the project manifest | hard |
| **security** | no hard-coded credentials on added lines | hard |
| **duplication** | added blocks that already exist in the workspace | advisory |
| **design** | repository rules for forbidden and required calls | hard |
| **density / cohesion** | logic density and multi-area sprawl signals | advisory |
| **deadcode** | commented-out code blocks added by the change | advisory, opt-in |
| **build-smell** | hardcoded paths, unpinned base images, CI changes that hide failing tests | advisory, opt-in |
| **tangled-change** | one change mixes more file categories than the policy allows | advisory, opt-in |
| **change-policy** | declarative PR-shape policies (for example the `oss-maintainer` pack) | configurable, opt-in |
| **review-routing / review-effort / change-category** | review tier, size band, and change category; never block | advisory, opt-in |
| **rules** | YAML rule packs for any framework (ships an `airflow` pack; add your own in `.aiv/rules/`) | configurable |
| **external** | folds ruff, semgrep, gitleaks, or any SARIF producer into the same verdict | configurable |
| **doc-integrity / pr-metadata / license-header** | docs links and paths, PR hygiene, source headers | opt-in |
| **jev** | calibrated yes/no questions from a decision model, printed beside the evidence | advisory, opt-in |

## The trust boundary

<p align="center"><img src="docs/images/aiv-trust-evidence.svg" alt="AIV immutable policy and evidence chain" width="900" /></p>

**Trust boundary.** A symbolic base ref is pinned once. Policy blobs are materialized into a private snapshot, consumed by gates, hashed into evidence, and named by the audit record.

A change cannot switch off the gate that judges it:

- In fail-closed CI (`--require-trusted-config`), policy is read from the **base ref** and the complete `.aiv/` policy tree must match it. That protects config, design rules, rule packs, and baselines together; policy changes are reviewed in a separate run.
- `aiv verify --require-trusted-policy --policy-ref <ref>` also refuses policy-tree drift and binds the resolved base commit into the policy/evidence digest.
- `/aiv skip` is **disabled**: an author email plus a generic good-signature flag does not authenticate an approved signer, so a full-run bypass is never honored. Every attempt is surfaced as `[SKIP-IGNORED]` and the gates run anyway.
- A file-level disable must name a rule; a bare directive suppresses nothing.
- When a check cannot run (missing toolchain, unreachable registry) it says so, instead of passing quietly.
- AIV blocks a merge only when its check is **required** in branch protection or a ruleset. A pull request can edit or delete workflow files; AIV cannot block when its check is optional or its workflow is removed.
- Weakening the suite is reported: `test-adequacy.weakened-test` (on by default) flags removed tests, removed assertions, and added skip or focus markers. `build-smell.ci-weakened` (opt-in) flags `|| true`, `continue-on-error: true`, `-DskipTests`, removed test steps, and deleted CI files. Both are advisory.

## Evidence, reports, and proposals

- **Tamper-evident audit.** Every run can append to a SHA-256 hash chain whose head prints in the CI log and the PR comment; verify later with `aiv audit verify --expect-head`.
- **Evidence report.** `aiv report` turns the audit log into a static HTML report with a per-rule calibration table and a JSONL export for DuckDB.
- **Proposal checks.** `aiv proposal` checks improvement proposals (KIP, FLIP, SPIP on Confluence, JIRA, or files) for missing sections, leftover template text, and content changed after acceptance.

Details: [docs/EVIDENCE-AND-PROPOSALS.md](docs/EVIDENCE-AND-PROPOSALS.md).

## Modules

| Module | Purpose |
|--------|---------|
| [`aiv-api`](aiv-api/README.md) | Gate contract, models, dependency-free utilities (`JsonLite`) |
| [`aiv-core`](aiv-core/README.md) | Orchestrator: skip policy, severity, baseline, suppressions, notices |
| [`aiv-cli`](aiv-cli/README.md) | Command-line entry point and shaded jar; `verify`, base-ref config, audit, subcommands |
| [`aiv-plugin-syntax`](aiv-plugin-syntax/README.md) | `syntax`: changed files must parse |
| [`aiv-plugin-invariant-template`](aiv-plugin-invariant-template/README.md) | `invariant`: markers, placeholders, agent paste artifacts on added lines |
| [`aiv-plugin-dependency`](aiv-plugin-dependency/README.md) | `dependency`: imports must be declared |
| [`aiv-plugin-package-existence`](aiv-plugin-package-existence/README.md) | `package-existence`: dependencies must exist in their registry |
| [`aiv-plugin-security`](aiv-plugin-security/README.md) | `security`: secret patterns and entropy on added lines |
| [`aiv-plugin-test-adequacy`](aiv-plugin-test-adequacy/README.md) | `test-adequacy`: assertion-free, missing, unreferenced, weakened tests |
| [`aiv-plugin-design`](aiv-plugin-design/README.md) | `design` project rules and `cohesion` |
| [`aiv-plugin-duplication`](aiv-plugin-duplication/README.md) | `duplication`: added blocks already in the workspace |
| [`aiv-plugin-density`](aiv-plugin-density/README.md) | `density`: logic density and entropy |
| [`aiv-plugin-doc-integrity`](aiv-plugin-doc-integrity/README.md) | `doc-integrity`: links, fabricated paths, doc rules |
| [`aiv-plugin-prmeta`](aiv-plugin-prmeta/README.md) | `pr-metadata`: PR title and body hygiene |
| [`aiv-plugin-license-header`](aiv-plugin-license-header/README.md) | `license-header`: headers on added source files |
| [`aiv-plugin-external`](aiv-plugin-external/README.md) | `external`: fold any SARIF producer into the verdict |
| [`aiv-plugin-rules`](aiv-plugin-rules/README.md) | `rules`: generic YAML rule engine with rule packs |
| [`aiv-plugin-review-routing`](aiv-plugin-review-routing/README.md) | `review-routing`: review tier from paths, lines, and files |
| [`aiv-plugin-change-policy`](aiv-plugin-change-policy/README.md) | `change-policy`: declarative PR-shape policies |
| [`aiv-plugin-deadcode`](aiv-plugin-deadcode/README.md) | `deadcode`: added commented-out code |
| [`aiv-plugin-buildsmell`](aiv-plugin-buildsmell/README.md) | `build-smell`: build-file and CI smells |
| [`aiv-plugin-tangled`](aiv-plugin-tangled/README.md) | `tangled-change`: too many file categories in one change |
| [`aiv-plugin-revieweffort`](aiv-plugin-revieweffort/README.md) | `review-effort`: size band from lines and files |
| [`aiv-plugin-change-category`](aiv-plugin-change-category/README.md) | `change-category`: one category per change |
| [`integrations/jev-bedrock-adapter/`](integrations/jev-bedrock-adapter/README.md) | JEV System One adapter for Amazon Bedrock, including production GitHub OIDC Terraform |
| [`aiv-plugin-jev`](aiv-plugin-jev/README.md) | `jev`: optional decision-model questions, advisory only |
| [`aiv-audit`](aiv-audit/README.md) | SHA-256 hash-chained, tamper-evident log |
| [`aiv-report`](aiv-report/README.md) | Evidence report with per-rule calibration, JSONL export |
| [`aiv-proposal`](aiv-proposal/README.md) | KIP, FLIP, SPIP checks |
| [`aiv-governance`](aiv-governance/README.md) | Standalone delegate/fallback/human-routing library; not bundled in CLI |
| [`aiv-adapter-git`](aiv-adapter-git/README.md) | Git and in-memory diff providers |
| [`aiv-adapter-github`](aiv-adapter-github/README.md) | Stdout, GitHub Checks, review comments, labels |

## Build and run

```bash
mvn clean verify
java -jar aiv-cli/target/aiv-cli-<version>.jar --diff origin/main
```

**Exit codes:** `0` pass · `1` a blocking gate failed · `2` bad args/config · `3` git failure.

**Structured output:** `--output-json` (schema with per-gate findings), `--output-sarif` (SARIF 2.1.0), `--publish-github-checks`, `--label-pr-on-advisory`. Machine-only CI: pair `--quiet` with `--output-json`.

**What a pass did not check:** a gate can pass while skipping some files (for example a language the syntax check cannot parse, or a package registry it could not reach). Every surface lists those: the JSON report has `fully_checked` and `not_checked`, SARIF has `fullyChecked` and `notCheckedSummary`, stdout prints a `Not checked:` line after `Overall:`, the GitHub Check title reads `AIV passed; ...`, and the findings comment and fix brief end with a not-checked list. A pass covers only what was checked.

Building AIV itself runs unit tests plus 100% line-coverage checks:

```bash
mvn clean verify
```

### Container image

The same JAR is published to GitHub Container Registry as `ghcr.io/vaquarkhan/aiv-cli`, with immutable release tags and `latest`. Use `latest` for an exploratory local run; resolve and pin the release tag and digest for production. The image includes Git, so mount a normal clone with full history (a `git worktree` will not work, because its `.git` file points outside the mounted folder):

```bash
docker pull ghcr.io/vaquarkhan/aiv-cli:latest
docker run --rm -v "$PWD:/workspace" ghcr.io/vaquarkhan/aiv-cli:latest --diff origin/main --head HEAD
```

On Windows PowerShell, use `-v "${PWD}:/workspace"`. Arguments after the image name go to `aiv-cli`, so the exit codes above apply. Verify the image was built from this repository before you run it:

```bash
gh attestation verify oci://ghcr.io/vaquarkhan/aiv-cli:latest --repo vaquarkhan/aiv-integrity-gate
```

Details, including the attestation and how to republish an image for an existing release, are in [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## Documentation

Start at the [documentation site](https://vaquarkhan.github.io/aiv-integrity-gate/) or the [docs folder](docs/README.md).

| Document | Audience |
|----------|----------|
| [docs/TUTORIAL.md](docs/TUTORIAL.md) | First source-build and strict run |
| [docs/HELLO-WORLD.md](docs/HELLO-WORLD.md) | Exercise the gates one by one |
| [docs/MODULE-ADOPTION-GUIDE.md](docs/MODULE-ADOPTION-GUIDE.md) | Mandatory/optional modules and profiles |
| [docs/PRE-COMMIT.md](docs/PRE-COMMIT.md) | Commit-time install |
| [`integrations/jev-bedrock-adapter/`](integrations/jev-bedrock-adapter/README.md) | JEV System One adapter for Amazon Bedrock, including production GitHub OIDC Terraform |
| [docs/GITHUB-QUICKSTART.md](docs/GITHUB-QUICKSTART.md) | five-minute released Action setup, strict policy, GitHub Check and SARIF upload |
| [docs/RELEASE-CANDIDATE.md](docs/RELEASE-CANDIDATE.md) | hardened release conditions and post-release smoke test |
| [docs/RELEASING.md](docs/RELEASING.md) | release runbook, failure recovery, and internal-build and rollback path for adopters |
| [docs/MARKETPLACE.md](docs/MARKETPLACE.md) | publish a release to GitHub Marketplace (manual UI step) |
| [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) | Enable in a repo / CI |
| [docs/MCP.md](docs/MCP.md) | `aiv verify` and MCP wiring |
| [docs/AIDLC.md](docs/AIDLC.md) | AI-DLC sensor integration |
| [docs/DEVELOPER-CONFIGURATION.md](docs/DEVELOPER-CONFIGURATION.md) | `.aiv/config.yaml` and CLI flags |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 32-project module, runtime, trust, evidence, and deployment architecture |
| [Article](docs/blog/AIV-VERIFIABLE-CHANGE.md) | Long-form verification-gap and architecture narrative |
| [docs/DEVELOPER-GUIDE.md](docs/DEVELOPER-GUIDE.md) | Build and contribute |
| [docs/EVIDENCE-AND-PROPOSALS.md](docs/EVIDENCE-AND-PROPOSALS.md) | Audit log, report, proposal checks |
| [Adversarial product review](docs/ADVERSARIAL-PRODUCT-REVIEW.md) | Historical hardening ledger (2026-11-08, release 2.0); not a current certification |

## Roadmap

This list is future work only. Shipped capabilities stay in the sections above: 23 gates, pinned policy, `aiv verify`, deterministic review dispositions, rule-scoped optional JEV, GitHub evidence surfaces, triage label apply, and the SHA-256 audit chain.

### Next

- **MCP server.** Wrap the existing `aiv verify` JSON contract as a local MCP server so an agent can read `.aiv` design rules and re-run the same verdict before a pull request opens. The JSON contract already exists. The server binary does not.
- **Wider embedded parsing.** SWC now parses TypeScript, JSX, and TSX without a local Node parser. Extend embedded coverage to additional languages only after a measured corpus shows low false-positive and false-negative rates.
- **Package provenance.** Keep `package-existence` as the registry check. Add an advisory signal for a newly declared package that is very new, has no source link, or needs a person to approve the dependency. A young package is not treated as malware by age alone.
- **Error-masking rules.** Advisory checks for an empty catch, a swallowed async rejection, a stub return, or a test that only asserts a mock. These start advisory and are measured on the repository before any rule can fail CI.

### Later

- **Native binary.** Ship a native CLI after startup time is measured on this project. Do not claim a latency number before that measurement.
- **Diff-scoped mutation proof.** An opt-in CI check that mutates only changed lines and asks whether the pull request tests kill those mutants. A negative control can show that a new bug-fix test fails on the pre-change commit. This stays off until a repository calibrates it.
- **Wider deterministic autofix.** Extend the current `--fix` cleanup to unused imports, missing license headers, and paste debris, then re-run the same gate. A model-written fix stays opt-in and must pass the gate again.
- **Review routing.** Use the existing effort and tier labels to decide whether an advisory model review runs. Record that choice. Do not claim a credit saving without a measured cohort.
- **Other source-control hosts.** Add native merge-request publishing for GitLab, Bitbucket, and Azure DevOps. CI snippets for GitLab and Azure already exist.
- **Signed evidence.** Optionally sign the `evidence_digest` with Sigstore or an in-toto attestation, so the verdict is bound to a CI identity. The hash chain and `aiv attest` stay tamper-evident records; they are not identity proofs.
- **Compliance export.** Map existing AIV and SARIF findings to a named control list. The hash chain remains tamper-evident evidence. It is not a SOC 2 certification.
- **Shared baseline.** A team may copy an organization baseline into each repository's protected branch. A central service must not replace the pinned `.aiv` policy that judges a change.

### Not planned

- Authorship detection, or a hard block based on which tool wrote the change. A repository may store its own disclosure record. That record is not proof of who wrote the code.
- Live close or draft of a pull request. Triage may propose those actions. Apply writes labels only.
- A review-minute or credit-savings claim without a labeled cohort on the adopting repository.

## License

[Apache License 2.0](LICENSE). Author: Viquar Khan.
