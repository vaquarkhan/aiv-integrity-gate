# Gate: `tangled-change`

## Why it exists

Flags one change that bundles many unrelated file categories, so a reviewer can ask for a split.

## When a finding is legitimate

The change touches more categories than `max_categories`. Source plus test is normal and stays under the default.

## How to fix

Split the pull request, or raise `max_categories` if this repository routinely ships those categories together.

## Related config

- `max_categories` default 3
- default off
