# Module: `aiv-plugin-change-category` (gate `change-category`)

This gate labels a change with one category and, when `review_categories` is set, marks that category worth review or deprioritised. It is advisory and off by default.

## Architecture role

Opt-in queue label. The maintainer owns the worth-review list. The gate never closes a pull request and never decides that a category is unimportant on its own.

## Runtime flow

1. Read `pr_title` from config. If it is blank, read `AIV_PR_TITLE`. The GitHub Action supplies that variable.
2. A conventional prefix wins: `feat`, `fix`, `docs`, `chore`, `ci`, `build`, `refactor`, `perf`, `test`, `style`.
3. If the title has no prefix, classify file composition: docs-only, test-only, or build/config-only. Anything mixed is `source-change`.
4. If `review_categories` is present, append `worth review` or `deprioritised`.
5. Emit `change-category.<category>`.

## Rule IDs

| Rule | Meaning | Severity |
|------|---------|----------|
| `change-category.feature` | feature title | advisory |
| `change-category.fix` | fix title | advisory |
| `change-category.docs` | docs title or docs-only files | advisory |
| `change-category.chore-build` | chore, CI, build, or build-only files | advisory |
| `change-category.refactor` | refactor title | advisory |
| `change-category.perf` | perf title | advisory |
| `change-category.test` | test title or test-only files | advisory |
| `change-category.formatting` | style title | advisory |
| `change-category.source-change` | source change with no clearer signal | advisory |

## Configuration

```yaml
gates:
  - id: change-category
    enabled: true
    severity: warn
    config:
      review_categories: [feature, fix, perf]
```

Local runs should set `AIV_PR_TITLE` when the title path should be used.

## Interactions

The shaded CLI discovers this gate through ServiceLoader. Demo scripts set `AIV_PR_TITLE` to simulate the Action.

## Failure behavior

The gate is advisory. A non-list `review_categories` value, or a non-string entry, is a configuration error and exits 2.

## Tests and build

`ChangeCategoryGateTest` covers discovery, title precedence, file composition, worth-review policy, prefixes, and invalid config. Tests inject the title environment so a shell `AIV_PR_TITLE` cannot change the verdict.

```bash
mvn -pl aiv-plugin-change-category test
mvn -pl aiv-plugin-change-category verify
```

## Boundary

A category label is a routing fact. The human decides which categories are worth review time.
