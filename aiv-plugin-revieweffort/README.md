# Module: `aiv-plugin-revieweffort` (gate `review-effort`)

This gate places a change in `fast-track`, `standard`, or `high-effort` from changed lines and file count. It is advisory and off by default.

## Architecture role

Opt-in queue ordering signal. The band is a size hint, not a quality verdict. The gate never blocks.

## Runtime flow

1. Read `high_lines`, `high_files`, `small_lines`, and `small_files`.
2. Use diff added plus deleted lines when that total is greater than zero.
3. When the diff totals are zero, count lines in changed-file content. In-memory demo diffs use this fallback.
4. `high-effort` if lines or files meet the high threshold.
5. `fast-track` if both lines and files are within the small thresholds.
6. Otherwise `standard`.
7. Emit one finding, `review-effort.<band>`.

## Rule IDs

| Rule | Meaning | Severity |
|------|---------|----------|
| `review-effort.fast-track` | small change | advisory |
| `review-effort.standard` | neither small nor high | advisory |
| `review-effort.high-effort` | large or wide change | advisory |

## Configuration

```yaml
gates:
  - id: review-effort
    enabled: true
    severity: warn
    config:
      high_lines: 400
      high_files: 20
      small_lines: 20
      small_files: 3
```

## Interactions

The shaded CLI discovers this gate through ServiceLoader. Demo policies set repository-specific thresholds.

## Failure behavior

The gate always reports an advisory band. A negative or non-numeric threshold is a configuration error and exits 2.

## Tests and build

`ReviewEffortGateTest` covers discovery, the three bands, the content-line fallback, custom thresholds, invalid config, and empty content.

```bash
mvn -pl aiv-plugin-revieweffort test
mvn -pl aiv-plugin-revieweffort verify
```

## Boundary

The band orders review work. It does not say whether the change is correct.
