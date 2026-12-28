# Five-minute GitHub setup

This guide resolves the current AIV CLI release from Maven Central metadata, then shows how to record and pin what production runs. It does not hardcode a patch version that becomes stale.

## Before you begin

- Your repository uses GitHub Actions.
- You can create `.aiv/config.yaml` and a workflow file.
- The workflow can check out full Git history.
- During evaluation, the workflow may resolve the current Maven release automatically.
- For production, record the resolved CLI version and checksum and pin the Action to the tested immutable commit SHA.

The latest published release is 3.0.7, which includes the 3.0.6 parser and routing features and the pull-request fact, run-budget, and parser-error fixes. The immutable Action and checksum pins below are updated after the published artifacts are verified.

## 1. Create an explicit policy

Run the released CLI once locally or add this starter policy directly:

```yaml
# .aiv/config.yaml
schema_version: 1
fail_fast: false

gates:
  - { id: syntax, enabled: true }
  - { id: invariant, enabled: true }
  - { id: dependency, enabled: true }
  - { id: package-existence, enabled: false }
  - { id: test-adequacy, enabled: true }
  - { id: security, enabled: false }
  - { id: design, enabled: false }
  - { id: density, enabled: true, severity: warn }
  - { id: cohesion, enabled: true, severity: warn }
  - { id: duplication, enabled: true, severity: warn }
  - { id: doc-integrity, enabled: false }
  - { id: pr-metadata, enabled: false }
  - { id: license-header, enabled: false }
  - { id: external, enabled: false }
  - { id: rules, enabled: false }
  - { id: jev, enabled: false }
  - { id: review-routing, enabled: false }
  - { id: change-policy, enabled: false }
  - { id: deadcode, enabled: false }
  - { id: build-smell, enabled: false }
  - { id: tangled-change, enabled: false }
  - { id: review-effort, enabled: false }
  - { id: change-category, enabled: false }
```

Commit the policy to the base branch. Strict AIV runs read policy from that protected base commit, not from a proposed pull request. For a high-volume queue, `aiv init --preset oss-maintainer` writes an advisory review-readiness profile. Replay a pull-request policy with [TRIAGE-REPLAY.md](TRIAGE-REPLAY.md) before enabling any live label apply.

## 2. Add the workflow

The workflow below resolves the latest Maven Central `<release>` at setup time. The Action is pinned to the full commit SHA of `v3.0.6`. The Action verifies the downloaded CLI against the checksum published with that release.

```yaml
name: AIV

on:
  pull_request:

permissions:
  contents: read
  checks: write
  security-events: write

jobs:
  aiv:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1
        with:
          fetch-depth: 0

      - id: aiv-release
        shell: bash
        run: |
          metadata="https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/maven-metadata.xml"
          version=$(curl -fsSL "$metadata" | sed -n 's:.*<release>\(.*\)</release>.*:\1:p')
          test -n "$version"
          echo "version=$version" >> "$GITHUB_OUTPUT"

      - name: Run AIV
        id: aiv
        continue-on-error: true
        uses: vaquarkhan/aiv-integrity-gate@a07985245c860b00cab2f5458e02d35b34c8564c # v3.0.6
        with:
          base-ref: origin/${{ github.base_ref }}
          aiv-version: ${{ steps.aiv-release.outputs.version }}
          output-json: aiv-report.json
          output-sarif: aiv-results.sarif
          publish-github-checks: "true"

      - name: Upload SARIF
        if: always() && steps.aiv.outcome != 'skipped'
        uses: github/codeql-action/upload-sarif@5895b2c9be147bc7f1c75ce72c5cb577febb1907
        with:
          sarif_file: aiv-results.sarif

      - name: Preserve the AIV result
        if: always()
        run: test "${{ steps.aiv.outcome }}" = success
```

### Pin a production release

For production, replace the dynamic `aiv-version` line in the workflow with the recorded version and checksum:

```yaml
          aiv-version: "3.0.6"
          cli-jar-sha256: 6a54c27c5296118a79f56b86a662fd4e7f3b7dc624d6982668689170eb5bc175
```

See [Maven version selection](MAVEN-VERSION.md).

## 3. Open a pull request

AIV reads the complete base-to-head diff, freezes the `.aiv` policy from the protected base ref, and emits:

- a required-check result for blocking findings;
- JSON evidence;
- SARIF 2.1.0 for code-scanning upload;
- optional GitHub Check annotations;
- optional advisory, deterministic-findings, review-tier, or shape-first disposition labels;
- the same review ticket in the GitHub job summary, including on fork PRs whose token cannot comment.

Make the AIV check required in branch protection or a repository ruleset. A pull request can edit or delete workflow files, and GitHub runs the workflow from the pull request. AIV can only block a merge when its check is required. To see workflow and test-suite edits in the report, enable `build-smell` (`build-smell.ci-weakened`); `test-adequacy.weakened-test` is on by default.

Start with blocking syntax and invariant rules only. Keep design, change policy, external tools, JEV, and review routing advisory or disabled until you have repository-specific calibration evidence.

## Optional labels and comments

Add `pull-requests: write` only if needed. Then add these Action inputs:

```yaml
          label-pr-on-advisory: "true"
          label-deterministic-findings: "true"
          deterministic-findings-label: "aiv:findings"
          comment-deterministic-findings: "true"
          label-review-tier: "true"
          label-review-disposition: "true"
          max-seconds: "600"
          git-capture-max-mb: "64"
```

The findings comment opens with a summary: whether the change is blocked and by which gates, the advisory count, anything AIV did not check, and the next step. The full findings table is collapsed below it. A passing Check also names what was not checked in its title, so a green check never implies full coverage.

## Try it first in shadow mode

To see what AIV would report before anyone depends on it, add `pull-requests: write` and set one input (Action 3.0.2 and later):

```yaml
          mode: shadow
```

Shadow mode posts one findings comment, labels advisory PRs, and keeps the step green even when a gate would block. Exit code 2 (bad config or arguments) still fails, so a broken setup is visible. Switch to `mode: gate` (the default) and make the check required once the findings match what your reviewers would ask for.

## Skip label (off by default)

A maintainer can let one pull request merge without AIV evaluating it by applying a label you name. The feature is disabled unless you set the input:

```yaml
on:
  pull_request:
    types: [opened, synchronize, reopened, labeled, unlabeled]
...
          skip-label: "aiv:skip"
          publish-github-checks: "true"
```

The `labeled` and `unlabeled` types make AIV run again when the label is added or removed. Without them, adding the label has no effect until the next push, and removing it does not bring the evaluation back.

AIV skips only when all of these hold; otherwise it runs every gate as usual and adds a `[SKIP-LABEL-REFUSED]` notice that says why:

- the event is `pull_request` or `pull_request_target` and the event payload names the pull request and its head commit;
- the pull request carries a label whose name equals `skip-label` exactly (case-sensitive; `aiv:Skip` does not match `aiv:skip`);
- the account that applied the label (from the `labeled` event, or from the issue events API on later pushes) has the `triage`, `write`, `maintain` or `admin` role on the repository, read through the GitHub API with `GITHUB_TOKEN`.

A pull request author without one of those roles cannot skip AIV by labelling their own change. A malformed event file, an API error or an unknown role refuses the skip.

A skip leaves a receipt instead of a silent pass:

- the JSON report has `"skipped": true`, `passed: false`, `fully_checked: false` and a `skip` object with `verdict` (`skipped`), `reason` (`maintainer-label`), `label`, `pull_request`, `head_sha`, `actor`, `actor_role`, `event`, `event_action` and `timestamp`. SARIF carries the same object under `runs[].properties.skip`;
- when you run the CLI with `--audit-log <file>` (`java -jar aiv-cli.jar --workspace . --skip-label aiv:skip --audit-log .aiv/audit.log`), the receipt is appended to the hash chain;
- with `publish-github-checks: "true"` the AIV check run concludes `neutral` with the title "AIV skipped by a maintainer label; this change was not evaluated";
- AIV removes the findings labels and comment that your enabled label and comment inputs manage, so earlier findings do not stay on a change that was not evaluated;
- the Action output `skipped` is `true` and the job summary names the label, the account and its role.

The step exits 0 on a skip, so a required AIV job check passes, and GitHub also counts a `neutral` check run as passing. Treat the label as a merge override: limit the `triage` and higher roles to people you trust with it, and review receipts in the JSON report or audit log.

The legacy `label-ai-slop`, `ai-slop-label`, and `comment-ai-slop` inputs remain supported for v1 compatibility. New policies should use deterministic-findings names and labels.

## Enable JEV separately

JEV is optional, advisory only, and requires a protected base policy plus a trusted AWS OIDC workflow. Follow [JEV on Amazon Bedrock](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/integrations/jev-bedrock-adapter/README.md). Do not put AWS credentials in the ordinary pull-request AIV workflow.

## Troubleshooting

- **Capability handshake failed**: use the version published with `trusted-policy` support.
- **Base policy unavailable**: use `fetch-depth: 0`, pass the correct base ref, and commit `.aiv/` before enabling strict mode.
- **SARIF upload failed**: grant `security-events: write` and ensure the AIV step produced the file.
- **Label/comment publication failed on a fork**: fork pull requests often receive a read-only GitHub token. The AIV verdict remains valid.

For the full configuration surface, see [DEVELOPER-CONFIGURATION.md](DEVELOPER-CONFIGURATION.md) and [DEPLOYMENT.md](DEPLOYMENT.md).
