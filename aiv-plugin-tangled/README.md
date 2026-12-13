# Module: `aiv-plugin-tangled` (gate `tangled-change`)

This gate flags a change that touches more file categories than `max_categories`. It is advisory and off by default.

## Architecture role

Opt-in queue signal. It asks a reviewer to consider splitting a sprawling pull request. It does not decide that the change is wrong.

## Runtime flow

1. Read `max_categories`. The default is 3.
2. Classify each changed path as `ci`, `docs`, `test`, `build`, `config`, or `source`.
3. Count distinct categories.
4. If the count is greater than `max_categories`, emit `tangled-change.many-categories`.

A source file plus its test is two categories and stays under the default limit.

## Rule IDs

| Rule | Meaning | Severity |
|------|---------|----------|
| `tangled-change.many-categories` | the change spans more categories than the configured maximum | advisory |

## Configuration

```yaml
gates:
  - id: tangled-change
    enabled: true
    severity: warn
    config:
      max_categories: 3
```

## Interactions

The shaded CLI discovers this gate through ServiceLoader. Demo policies enable it as advisory.

## Failure behavior

The finding is advisory. `max_categories` below 1 is a configuration error and exits 2.

## Tests and build

`TangledChangeGateTest` covers discovery, a cohesive source-plus-test change, a four-category change, the configurable threshold, blank paths, invalid config, and the category classifier.

```bash
mvn -pl aiv-plugin-tangled test
mvn -pl aiv-plugin-tangled verify
```

## Boundary

Category count is a split prompt. It is not a quality verdict.
