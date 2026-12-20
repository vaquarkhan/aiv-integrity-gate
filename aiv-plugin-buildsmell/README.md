# Module: `aiv-plugin-buildsmell` (gate `build-smell`)

This gate flags hardcoded paths, non-allowlisted remote URLs, unpinned container base images, and CI changes that can hide failing tests. It is advisory and off by default.

## Architecture role

Opt-in review signal for build reproducibility. The gate does not call the network.

## Runtime flow

1. Select build files: Dockerfile, `pom.xml`, `*.gradle`, Makefile, GitHub workflow YAML, and `.gitlab-ci.yml`.
2. When a raw diff is present, inspect added lines only. When it is absent, inspect added files only.
3. Flag `FROM` images with no tag, an empty tag, or the `latest` tag. A digest pin is accepted.
4. Flag absolute developer paths and `http`/`https` URLs whose host is outside the schema allowlist.
5. Maven and W3C schema hosts are allowlisted.
6. In CI files (`.github/workflows/`, `.gitlab-ci.yml`), flag added `|| true`, `|| exit 0`, `|| :`, `set +e`, `continue-on-error: true`, and `allow_failure: true`.
7. In any build file, flag added test skips: `-DskipTests`, `-DskipITs`, `-Dmaven.test.skip=true`, `-Dmaven.test.failure.ignore=true`, `<skipTests>true<`, `<testFailureIgnore>true<`, Gradle `-x test`, and `pytest --collect-only`.
8. Flag a CI file whose diff removes more test command lines (`mvn ... verify`, `gradle ... test`, `pytest`, `tox`, `npm test`, `go test`, `cargo test`) than it adds, and a deleted CI file.

## Rule IDs

| Rule | Meaning | Severity |
|------|---------|----------|
| `build-smell.hardcoded-path` | added build line contains a developer path or a non-allowlisted URL | advisory |
| `build-smell.unpinned-base-image` | added `FROM` line uses `latest`, a blank tag, or no tag | advisory |
| `build-smell.ci-weakened` | added line masks failures or skips tests, test commands removed from a CI file, or a CI file deleted | advisory |

## Configuration

```yaml
gates:
  - id: build-smell
    enabled: true
    severity: warn
```

The gate has no extra keys. Enable it explicitly.

## Interactions

The shaded CLI discovers this gate through ServiceLoader. Airflow and Iceberg demo policies enable it as advisory.

## Failure behavior

Findings are advisory. Non-build files are ignored. Deleted files are skipped except deleted CI files. `|| true` in a Makefile or Dockerfile is not reported, because cleanup commands use it routinely.

The gate cannot see a workflow that was removed or a check that was made optional in repository settings. Make the AIV check required in branch protection or a ruleset.

## Tests and build

`BuildSmellGateTest` covers discovery, `latest` images, remote URLs, allowlisted schema URLs, hardcoded paths, digest pins, added-line scoping, ignored source files, CI failure masking, test skips, removed test commands, and deleted workflows.

```bash
mvn -pl aiv-plugin-buildsmell test
mvn -pl aiv-plugin-buildsmell verify
```

## Boundary

A build smell is a reproducibility cue. It is not a verdict that the change is unsafe.
