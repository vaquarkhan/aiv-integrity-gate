# Release runbook and recovery path

This page lets a second maintainer cut an AIV release without help, and lets an adopter keep running AIV if releases stop. The release conditions and the post-release smoke test are in [RELEASE-CANDIDATE.md](RELEASE-CANDIDATE.md). This page adds the commands, the access each step needs, and what to do when a step fails.

The project has one release-capable maintainer today. Adding a second one is a project decision. This page does not make it.

## Access a release operator needs

| Step | Access |
|---|---|
| Merge the release pull request and push the tag | Admin or maintain role on `vaquarkhan/aiv-integrity-gate` (tags `v*` run the release workflow) |
| GitHub release, JAR asset, `.sha256`, attestations, GHCR image | None beyond the tag push. [`release-github.yml`](../.github/workflows/release-github.yml) uses `GITHUB_TOKEN` |
| Maven Central | Repository secrets `CENTRAL_TOKEN_USERNAME`, `CENTRAL_TOKEN_PASSWORD`, `GPG_PRIVATE_KEY`, `GPG_PASSPHRASE`, and the verified `io.github.vaquarkhan` namespace on central.sonatype.com |
| GHCR package visibility and Actions access | Owner of the `aiv-cli` package (Package settings) |
| Marketplace listing | Owner of the repository, in the GitHub UI ([MARKETPLACE.md](MARKETPLACE.md)) |

The Central token and GPG key are held by the current maintainer. A second operator needs their own Central user token on the same namespace and a GPG key whose public half is on a public keyserver. Store them as the same four repository secrets.

## 1. Bump the version

Work on a branch from `main`. Pick the next version `X.Y.Z` (no `v` prefix).

```bash
mvn -B -ntp org.codehaus.mojo:versions-maven-plugin:2.16.2:set -DnewVersion=X.Y.Z -DgenerateBackupPoms=false -DupdateBuildOutputTimestampPolicy=never
scripts/sync-action-version.sh        # Windows: scripts/sync-action-version.ps1
```

`versions:set` updates the root `pom.xml` and every module. Leave `project.build.outputTimestamp` alone; it keeps the GitHub and Central JARs byte-identical. The sync script sets the `aiv-version` default in `action.yml`, `AIV_VERSION` in `presets/triage/aiv-triage-schedule.yml`, and `ARG AIV_VERSION` in the root `Dockerfile`.

Then:

- Move the `Unreleased` section of [CHANGELOG.md](../CHANGELOG.md) under `## X.Y.Z`.
- Update current-release install and usage lines (README, `CONTRIBUTING.md`, `aiv-cli/README.md`, `demos/`, tutorials) from the old version to `X.Y.Z`. Leave historical benchmark and proof references at the version they were measured with.
- Do not change the checksum pins in [DEPLOYMENT.md](DEPLOYMENT.md) or [GITHUB-QUICKSTART.md](GITHUB-QUICKSTART.md) yet. They need the published digest from step 5.

## 2. Validate locally

```bash
mvn -B -ntp clean verify
java -jar aiv-cli/target/aiv-cli-X.Y.Z.jar --version
java -jar aiv-cli/target/aiv-cli-X.Y.Z.jar verify --capabilities
python scripts/validate-docs.py
python scripts/validate-presets.py
python scripts/validate-release-contract.py
java -jar aiv-cli/target/aiv-cli-X.Y.Z.jar --workspace . --diff origin/main --require-trusted-config
```

`clean verify` enforces 100% line coverage. The capability output must contain `trusted-policy`. Open the release pull request and merge it only when every check passes: `aiv` and the shared checks from [`checks.yml`](../.github/workflows/checks.yml) (`Python suites`, `CLI e2e regression`, `Release contract and presets`).

## 3. Tag

Tag the merge commit on `main`, not the branch head:

```bash
git fetch origin
git tag -a vX.Y.Z -m "Release X.Y.Z" origin/main
git push origin vX.Y.Z
```

The tag push runs "Release (GitHub)". It stops if the tag does not match the committed `pom.xml` version. Before it builds or publishes anything, it runs [`checks.yml`](../.github/workflows/checks.yml) on the tagged commit: the Python suites, `validate-docs.py`, the CLI E2E regression, `validate-release-contract.py` and `validate-presets.py`. The release job then runs `mvn clean verify`. "Publish to Maven Central" runs the same `checks.yml` on the tag before `mvn clean deploy`, which runs the tests and coverage check again.

## 4. GitHub release and GHCR image

Watch the "Release (GitHub)" run. It builds and tests the tag, attaches `aiv-cli-X.Y.Z.jar` and `aiv-cli-X.Y.Z.jar.sha256`, attests the JAR, and pushes `ghcr.io/vaquarkhan/aiv-cli:X.Y.Z` and `:latest` with an attestation.

Check:

```bash
gh release view vX.Y.Z --repo vaquarkhan/aiv-integrity-gate
gh release download vX.Y.Z --repo vaquarkhan/aiv-integrity-gate --pattern 'aiv-cli-X.Y.Z.jar*'
sha256sum -c aiv-cli-X.Y.Z.jar.sha256
gh attestation verify aiv-cli-X.Y.Z.jar --repo vaquarkhan/aiv-integrity-gate
gh attestation verify oci://ghcr.io/vaquarkhan/aiv-cli:X.Y.Z --repo vaquarkhan/aiv-integrity-gate
docker pull ghcr.io/vaquarkhan/aiv-cli:X.Y.Z
```

If the release exists but the image push failed, run "Publish image (GHCR)" ([`publish-image.yml`](../.github/workflows/publish-image.yml)) with `release_version: X.Y.Z`. It rebuilds the image from the attached JAR after checking its `.sha256`. A first push creates the GHCR package as private; make it public in Package settings.

## 5. Maven Central

Run "Publish to Maven Central" ([`publish-maven-central.yml`](../.github/workflows/publish-maven-central.yml)) from the Actions tab with `release_version: X.Y.Z`, or:

```bash
gh workflow run publish-maven-central.yml --repo vaquarkhan/aiv-integrity-gate -f release_version=X.Y.Z
```

It checks out the tag and refuses to deploy if the tag commit or version does not match. Central can take some time to show a new version on `repo1.maven.org`. Then confirm the Central JAR is the same bytes as the GitHub asset:

```bash
curl -fsSL -o central.jar https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/X.Y.Z/aiv-cli-X.Y.Z.jar
curl -fsSL https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/X.Y.Z/aiv-cli-X.Y.Z.jar.sha256
sha256sum central.jar aiv-cli-X.Y.Z.jar
java -jar central.jar verify --capabilities
```

The two digests must match. If they do not, do not update the docs pins; open an issue and publish a fixed follow-up version.

## 6. Pin the docs and publish the listing

In a follow-up pull request:

- Set the release, both channel digests and the `cli-jar-sha256` pin in [DEPLOYMENT.md](DEPLOYMENT.md), and the CLI version, Action commit SHA and `cli-jar-sha256` in [GITHUB-QUICKSTART.md](GITHUB-QUICKSTART.md). `scripts/validate-release-contract.py` fails if another page pins a different digest.
- The Action commit SHA is `git rev-parse vX.Y.Z^{commit}`.

No floating major tag (such as `v3`) is published; adopters pin a full tag or commit SHA. Do not create one without a separate decision.

Publish the Marketplace release as described in [MARKETPLACE.md](MARKETPLACE.md), then run the post-release smoke test in [RELEASE-CANDIDATE.md](RELEASE-CANDIDATE.md).

## 7. Move main to the next snapshot

Before more features merge, move `main` to the next development version, for example `X.Y.(Z+1)-SNAPSHOT`, with the same `versions:set` command. Do not run the sync script: `action.yml`, the triage preset and the `Dockerfile` keep downloading the last published release from Maven Central, and the sync scripts refuse a `-SNAPSHOT` version. `scripts/validate-release-contract.py` fails if any of those three pins is a snapshot, if they disagree, or if a release `pom.xml` differs from them. A snapshot build reports its version in `--version`, and `aiv init --workflow` from a snapshot build tracks `main` instead of pinning an unpublished release.

## When a release step fails

- **Never move or delete a published tag, and never replace a release asset or Central artifact.** Central artifacts are immutable. Fix forward with `X.Y.(Z+1)`.
- **Release workflow failed before `gh release create`:** nothing was published. Fix on `main`, then delete the unpublished tag (`git push origin :refs/tags/vX.Y.Z`) only if no release, asset or image exists for it. Otherwise bump the version.
- **Release created, image missing:** run "Publish image (GHCR)".
- **Central deploy failed:** rerun "Publish to Maven Central" for the same tag. If Central rejected an already-published version, the artifacts are already there; verify them as in step 5.
- **A released version is broken:** publish a fixed version, add a CHANGELOG entry that names the broken version, and keep the docs pinned to the last good version until the fix is verified.

## For adopters: internal build and rollback

AIV runs from a JAR you pin. Nothing in a consumer workflow depends on this repository staying active, as long as you keep a copy of a released JAR or its source.

**Roll back to an earlier release.** Set the Action input `aiv-version` to the earlier version and its `cli-jar-sha256`, and pin `uses:` to that release's commit SHA. Earlier JARs stay on Maven Central and on the GitHub release pages. The hardened Action only accepts a CLI whose `verify --capabilities` output includes `trusted-policy`; check that before pinning an older version. Your `.aiv/` policy is plain files in your repository; keep it compatible with the version you pin (see [CHANGELOG.md](../CHANGELOG.md)).

**Mirror a release internally.** Copy `aiv-cli-X.Y.Z.jar` and its `.sha256` into an internal artifact store and use it from the Action:

```yaml
- uses: vaquarkhan/aiv-integrity-gate@<full commit SHA>  # or your internal fork of the Action
  with:
    cli-jar-url: https://artifacts.example.internal/aiv/aiv-cli-X.Y.Z.jar
    cli-jar-sha256: "<64 hexadecimal characters>"
```

For the container image, copy `ghcr.io/vaquarkhan/aiv-cli:X.Y.Z` into an internal registry and reference it by digest.

**Build from source.** The build needs JDK 17 and Maven.

```bash
git clone https://github.com/vaquarkhan/aiv-integrity-gate.git
cd aiv-integrity-gate
git checkout vX.Y.Z
mvn -B -ntp clean verify
sha256sum aiv-cli/target/aiv-cli-X.Y.Z.jar
```

From 3.0.5 the build is reproducible, so the digest should equal the published `.sha256` for that tag. Use the JAR with `cli-jar-path` in the Action, or host it and use `cli-jar-url` with its digest.

**Run a fork.** Fork the repository (or mirror it internally), apply patches on a branch from a release tag, and give the build a distinct version such as `X.Y.Z-internal.1` with `versions:set`. Pin consumers to your fork's commit SHA and your JAR digest. The Action and CLI read no state from the upstream repository at run time, except the optional `release-checksum-base` used when `aiv-version` is set without `cli-jar-sha256`; set `cli-jar-sha256` or `cli-jar-url` to avoid it.
