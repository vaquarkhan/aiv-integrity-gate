# Module: `aiv-plugin-buildsmell` (gate `build-smell`)

This gate flags hardcoded paths, non-allowlisted remote URLs, and unpinned container base images on added lines of build files. It is advisory and off by default.

## Architecture role

Opt-in review signal for build reproducibility. The gate does not call the network.

## Runtime flow

1. Select build files: Dockerfile, `pom.xml`, `*.gradle`, Makefile, GitHub workflow YAML, and `.gitlab-ci.yml`.
2. When a raw diff is present, inspect added lines only. When it is absent, inspect added files only.
3. Flag `FROM` images with no tag, an empty tag, or the `latest` tag. A digest pin is accepted.
4. Flag absolute developer paths and `http`/`https` URLs whose host is outside the schema allowlist.
5. Maven and W3C schema hosts are allowlisted.

## Rule IDs

| Rule | Meaning | Severity |
|------|---------|----------|
| `build-smell.hardcoded-path` | added build line contains a developer path or a non-allowlisted URL | advisory |
| `build-smell.unpinned-base-image` | added `FROM` line uses `latest`, a blank tag, or no tag | advisory |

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

Findings are advisory. Non-build files are ignored. Deleted files and files with no content are skipped.

## Tests and build

`BuildSmellGateTest` covers discovery, `latest` images, remote URLs, allowlisted schema URLs, hardcoded paths, digest pins, added-line scoping, and ignored source files.

```bash
mvn -pl aiv-plugin-buildsmell test
mvn -pl aiv-plugin-buildsmell verify
```

## Boundary

A build smell is a reproducibility cue. It is not a verdict that the change is unsafe.
