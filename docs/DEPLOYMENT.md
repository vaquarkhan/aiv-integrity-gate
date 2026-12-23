# Deploy AIV into a repository

AIV is a local/CI executable, not a long-running server. Deployment means placing a compatible CLI jar in the workflow, committing explicit `.aiv/` policy, and selecting the result surfaces required by the repository.

![AIV deployment topology](images/aiv-deployment-map.svg)

**Figure 1: Three deployment surfaces share one engine.** Developers run a small profile before commit. CI runs a strict policy-bound profile and publishes machine evidence. Agents and lifecycle tools call the schema-v2 verify contract.

## 1. Choose a distribution channel

### Release 3.0.4

Tag `v3.0.4` and the Action input `aiv-version: 3.0.4` are this release. Maven Central serves `io.github.vaquarkhan:aiv-cli:3.0.4`, and the GitHub release carries the same version with a `.sha256` file and a provenance attestation.

In 3.0.4 the two channels hold **different bytes** of the same source: the build did not yet fix archive timestamps. Verify the JAR against the checksum of the channel you downloaded from, and make the check fail on a mismatch:

```bash
V=3.0.4
REL="https://github.com/vaquarkhan/aiv-integrity-gate/releases/download/v$V"
curl -fsSL -o aiv-cli.jar "$REL/aiv-cli-$V.jar"
curl -fsSL -o aiv-cli.jar.sha256 "$REL/aiv-cli-$V.jar.sha256"
echo "$(cut -d' ' -f1 aiv-cli.jar.sha256)  aiv-cli.jar" | sha256sum -c -
```

| Channel (3.0.4) | SHA-256 |
|---|---|
| GitHub release asset | `4cad8a1b3c5e729dc569fcd5c0d24db501eb3b849847e311648f0948ede3b060` |
| Maven Central | `32906656c8baeb45c1cb8254d4785656cb5106bfa837092896ac28cd4726abd4` |

In the Action, pin 3.0.4 with `cli-jar-sha256: 32906656c8baeb45c1cb8254d4785656cb5106bfa837092896ac28cd4726abd4` (the Maven Central JAR it downloads), or use `cli-jar-url` with the GitHub asset and its checksum.

From 3.0.5 the build is reproducible: both channels hold identical bytes, and with `aiv-version` and no `cli-jar-sha256` the Action checks the Maven Central JAR against the `.sha256` published on the GitHub release and stops on a mismatch or a missing checksum. An explicit `cli-jar-sha256` always takes precedence.

### Verify provenance and use the container image (3.0.2 and later)

Each GitHub Release built by `.github/workflows/release-github.yml` attaches `aiv-cli-<version>.jar.sha256` next to the JAR and records a SLSA build-provenance attestation for the JAR. The same JAR is published as a container image, `ghcr.io/vaquarkhan/aiv-cli:<version>`, with its own attestation. Verify either with the GitHub CLI:

```bash
gh attestation verify aiv-cli-<version>.jar --repo vaquarkhan/aiv-integrity-gate
gh attestation verify oci://ghcr.io/vaquarkhan/aiv-cli:<version> --repo vaquarkhan/aiv-integrity-gate
```

Run the image against a checkout with full history; no JDK is needed on the host:

```bash
docker run --rm -v "$PWD:/workspace" ghcr.io/vaquarkhan/aiv-cli:<version> --diff origin/main --head HEAD
```

The attestation proves which workflow and commit built the artifact. It does not prove who reviewed the code. The Maven Central JAR is built by a separate workflow from the same tag. Up to 3.0.4 its bytes differ from the GitHub asset; from 3.0.5 the fixed `project.build.outputTimestamp` makes the two builds byte-identical, so the GitHub `.sha256` and attestation also cover the Central JAR.

If a release exists but its image was not pushed, run `.github/workflows/publish-image.yml` (Actions, "Publish image (GHCR)") with the release version. It downloads the JAR attached to that release, checks it against the attached `.sha256`, then builds, smoke-tests, pushes and attests the image. The repository needs Write access to the `aiv-cli` package under Package settings, Manage Actions access.

### Build tag v3.0.4

```bash
git clone https://github.com/vaquarkhan/aiv-integrity-gate.git
cd aiv-integrity-gate
git checkout v3.0.4
mvn clean verify
export AIV_JAR="$(pwd)/aiv-cli/target/aiv-cli-3.0.4.jar"
java -jar "$AIV_JAR" verify --capabilities
```

A compatible jar reports a successful capability handshake containing `trusted-policy` and `policy-tree-digest`.

For consumer CI, pass that jar through `cli-jar-path` or `cli-jar-url`, or set `aiv-version: 3.0.4`. Do not clone a mutable default branch in every consumer build.

## 2. Choose an explicit profile

```bash
java -jar "$AIV_JAR" init --preset minimal --workspace /path/to/project
java -jar "$AIV_JAR" init --preset java-ci --workspace /path/to/project
java -jar "$AIV_JAR" init --preset agent-paste-strict --workspace /path/to/project
java -jar "$AIV_JAR" init --preset oss-maintainer --workspace /path/to/project
```

All presets explicitly name all 23 gates. Add `--workflow` (3.0.2 and later) to also write a starter `.github/workflows/aiv.yml` pinned to the CLI version. `oss-maintainer` turns on advisory PR metadata, change-policy, and review-routing. See [MODULE-ADOPTION-GUIDE.md](MODULE-ADOPTION-GUIDE.md) for gate/module prerequisites and profile matrices. Replay a pull-request policy with [TRIAGE-REPLAY.md](TRIAGE-REPLAY.md) before applying labels.

## 3. Commit policy

```text
.aiv/
  config.yaml
  design-rules.yaml
  doc-rules.yaml
  baseline.txt
  rules/team.yaml
```

Keep policy inputs under `.aiv/`. Commit them to the primary branch and protect changes through review. AIV pins the base ref to one commit OID and materializes those Git blobs into an immutable snapshot for each run.

## 4. Local developer path

```bash
java -jar "$AIV_JAR" --workspace . --diff origin/main --head HEAD
```

For staged/pre-commit setup, see [PRE-COMMIT.md](PRE-COMMIT.md). Local profiles should stay small enough to give useful feedback without depending on services that are unavailable on developer machines.

## 5. Strict CI command

```bash
java -jar "$AIV_JAR" \
  --workspace . \
  --diff origin/main \
  --head HEAD \
  --require-trusted-config \
  --output-json aiv-report.json \
  --output-sarif aiv-results.sarif \
  --audit-log .aiv/audit.log
```

Strict mode fails when base policy is unavailable, the live `.aiv` tree differs, ignored extras exist, a symlink/path escape is present, or a blocking gate fails.

## 6. Hardened composite Action

The current source Action intentionally has no unsafe default release version. Supply a compatible jar:

```yaml
name: AIV
on: [pull_request]
permissions:
  contents: read
  checks: write
  pull-requests: write
jobs:
  aiv:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1
        with:
          fetch-depth: 0
      - uses: vaquarkhan/aiv-integrity-gate@v3.0.4
        with:
          base-ref: origin/${{ github.base_ref }}
          aiv-version: "3.0.4"
          cli-jar-sha256: 32906656c8baeb45c1cb8254d4785656cb5106bfa837092896ac28cd4726abd4   # aiv-cli-3.0.4.jar on Maven Central
          publish-github-checks: "true"
          label-pr-on-advisory: "true"
          mode: gate                    # or shadow: comment and label, never block
```

   Prefer a release tag or an immutable commit SHA for `uses:`. `aiv-version: 3.0.4` pulls the Central jar, and `cli-jar-sha256` makes the Action stop if its bytes differ from the published `.sha256`. `mode: shadow` (3.0.2 and later) is useful for a trial period before the check is required.

The Action:

1. sets up Java,
2. resolves the jar from path/URL/version,
3. requires a positive `verify --capabilities` handshake,
4. runs with `--require-trusted-config`,
5. writes JSON and SARIF,
6. optionally publishes Checks/labels/comments.

## 7. GitHub permissions

Grant only what is used:

```yaml
permissions:
  contents: read
  checks: write          # only for --publish-github-checks
  pull-requests: write   # only for labels/comments
```

Fork PR tokens may not have write permission. Explicit publication errors are reported; the gate result remains separate from publication.

## 8. Other CI systems

Any system that can run Java can execute AIV:

```bash
java -jar aiv-cli.jar --workspace . --diff "$BASE_REF" --head "$HEAD_REF" \
  --require-trusted-config --output-json aiv-report.json --output-sarif aiv-results.sarif
```

The requirements are:

- full Git history/base ref available,
- JDK 17+,
- compatible AIV jar,
- `.aiv/` policy on the base branch,
- optional external tool/registry/model prerequisites for enabled gates.

See [CI-SNIPPETS.md](CI-SNIPPETS.md).

## 9. Agent and MCP-style integration

```bash
java -jar aiv-cli.jar verify --request change.json --workspace . \
  --policy-ref origin/main --require-trusted-policy
```

Stdout is one JSON object; stderr contains diagnostics. See [MCP.md](MCP.md).

## 10. AI-DLC integration

Use the complete plugin under `integrations/aidlc/plugin/`. Advisory file mode gives fast feedback; blocking full-request mode requires trusted policy and rejects undeclared external inputs. See [AIDLC.md](AIDLC.md).

## 11. Evidence retention

`--audit-log` writes an OS-locked hash chain. Preserve the returned head outside the log for independent verification:

```bash
java -jar aiv-cli.jar audit verify .aiv/audit.log --expect-head <head>
java -jar aiv-cli.jar report --audit-log .aiv/audit.log --out aiv-evidence.html
```

Choose retention/access control based on the paths/messages/metadata your records contain.

## 12. Deployment checklist

- [ ] compatible jar passes `verify --capabilities`
- [ ] explicit profile lists all 23 gates
- [ ] policy sidecars live under `.aiv/`
- [ ] `.aiv/` is committed to the primary branch
- [ ] CI fetches complete base history/ref
- [ ] strict CI uses `--require-trusted-config`
- [ ] the AIV check is required in branch protection or a ruleset (AIV cannot block when the check is optional or its workflow is removed)
- [ ] `build-smell` is enabled if CI weakening (`|| true`, `continue-on-error`, removed test steps) should be reported
- [ ] external gate tools are pinned/installed
- [ ] registry/model dependencies are intentional
- [ ] JSON/SARIF artifacts are retained as needed
- [ ] GitHub permissions are least privilege
- [ ] audit head is externally anchored if tamper evidence is required
- [ ] project has documented suppression/override review

## 13. Verification

Run a clean change and one intentional failure. Confirm:

- expected exit code,
- finding rule/path/line,
- SARIF severity,
- policy commit/source in verify output,
- Action capability handshake,
- audit chain verification.

Full lab: [HELLO-WORLD.md](HELLO-WORLD.md).

**Author:** Viquar Khan
