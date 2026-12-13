# Gate: `change-category`

## Why it exists

Labels each change so a maintainer can review chosen categories first.

## When a finding is legitimate

Every enabled run emits one category. `review_categories` only adds worth-review or deprioritised. It does not close the change.

## How to fix

There is nothing to fix in the source. Change `review_categories` when review priorities change. Set `AIV_PR_TITLE` for a local title-based category.

## Related config

- `pr_title`
- `review_categories`
- default off
