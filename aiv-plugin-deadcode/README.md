# Module: `aiv-plugin-deadcode` (gate `deadcode`)

This gate flags runs of commented-out code added by a change. It is advisory and off by default.

## Architecture role

Opt-in review signal. A finding never blocks CI. The gate reads changed-file content and, when a raw diff is present, only added lines.

## Runtime flow

1. Read `min_lines` from gate config. The default is 3. A value below 1 is a configuration error.
2. If the raw diff is present, record added line numbers from the hunks.
3. If the raw diff is absent, scan added files only. Modified files are skipped so legacy comments are not re-reported.
4. Classify each in-scope line as a comment. Ignore shebangs, prose, TODO/FIXME/XXX, URLs, ellipsis comments, and JavaDoc tags.
5. A comment is treated as code when the comment body contains code punctuation or a common statement keyword.
6. Emit `deadcode.commented-out-block` when a consecutive run reaches `min_lines`.

## Rule IDs

| Rule | Meaning | Severity |
|------|---------|----------|
| `deadcode.commented-out-block` | added commented-out code run of at least `min_lines` | advisory |

## Configuration

```yaml
gates:
  - id: deadcode
    enabled: true
    severity: warn
    config:
      min_lines: 3
```

`min_lines` is the shortest commented-out run that is reported.

## Interactions

The shaded CLI discovers this gate through ServiceLoader. Enable it in `.aiv/config.yaml`. Demo policies in `demos/airflow` and `demos/iceberg` turn it on as advisory.

## Failure behavior

The gate is advisory. Invalid `min_lines` raises `IllegalArgumentException`, which the CLI reports as exit 2. Missing content is skipped.

## Tests and build

`DeadCodeGateTest` covers ServiceLoader discovery, a three-line commented block, ignored prose and metadata comments, the `min_lines` threshold, added-line scoping, deleted files, block comments, and invalid config.

```bash
mvn -pl aiv-plugin-deadcode test
mvn -pl aiv-plugin-deadcode verify
```

## Boundary

Commented-out code is a review cue. The gate does not decide whether the surrounding change is useful.
