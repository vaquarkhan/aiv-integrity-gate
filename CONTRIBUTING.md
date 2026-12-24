# Contributing to AIV Integrity Gate

Thanks for helping improve AIV. This project is Apache-2.0 licensed and is **not** an Apache Software
Foundation project. Apache Airflow® and Apache Iceberg® are trademarks of the ASF.

## Ground rules

- Be respectful ,  see [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
- Keep PRs focused and small. A change that bundles unrelated work is hard to review; split it.
- Every behavioral change ships with a test. We dogfood our own gates (see "Run AIV on your own change").
- No secrets, generated artifacts, or vendored build output in commits.

## Build and test

Requires JDK 17 or newer and Maven.

```bash
# build everything
mvn -B -ntp package

# build + test a single module and its dependencies
mvn -pl aiv-plugin-<name>,aiv-core -am test

# build the CLI jar
mvn -pl aiv-cli -am package -DskipTests   # → aiv-cli/target/aiv-cli-<version>.jar (the root pom.xml version)
```

## Run AIV on your own change (dogfood)

Before opening a PR, run the gate on your diff:

```bash
java -jar aiv-cli/target/aiv-cli-<version>.jar --workspace . --diff origin/main --head HEAD --output-json out.json
```

If a `blocks_ci: true` gate failed, fix it. If `review-effort` is `high-effort` or `tangled-change` fires,
split the change into focused PRs.

## Adding a new gate

A gate is a module implementing `io.github.vaquarkhan.aiv.port.QualityGate`
(`String getId()` + `GateResult evaluate(AIVContext)`), discovered via `ServiceLoader`. Register it in
**four** places or it compiles and unit-tests green but is silently absent from the shaded CLI:

1. reactor `pom.xml` → `<modules>`
2. parent `pom.xml` → `<dependencyManagement>`
3. `aiv-cli/pom.xml` → `<dependencies>`
4. `src/main/resources/META-INF/services/io.github.vaquarkhan.aiv.port.QualityGate`

Then add the id to `Orchestrator.DEFAULT_OFF_GATES` if it should be opt-in. New gates start **advisory**
and **precision-first** (a finding backed only by opinion is noise, not a block). See the gate reference
in [`docs/gates/reference.html`](docs/gates/reference.html) and the config keys in
[DEVELOPER-CONFIGURATION](docs/DEVELOPER-CONFIGURATION.md).

## Coding style

- Java: follow the existing style in the module you touch; keep gates deterministic and side-effect-free on
  the blocking path. No network calls in a gate except where explicitly designed (`package-existence`,
  `external`, `jev`).
- Tests use JUnit 5. Cover a true positive, a near-miss that must NOT fire (precision-first), and an
  unparseable/edge input that must skip.

## Pull requests

- Reference an issue where one exists; describe the problem and the approach in your own words.
- Keep the description matched to the diff (the `change-policy` gate checks this).
- Sign off your commits (`git commit -s`) to certify the Developer Certificate of Origin.

## Reporting bugs and security issues

- Functional bugs: open a GitHub issue with a minimal reproducer.
- Security vulnerabilities: do **not** open a public issue ,  follow [SECURITY.md](SECURITY.md).
