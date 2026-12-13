# Gate: `review-effort`

## Why it exists

Gives each change a size band so a queue can be ordered by review cost.

## When a finding is legitimate

Every enabled run emits one band: `fast-track`, `standard`, or `high-effort`.

## How to fix

There is nothing to fix in the code. Adjust the thresholds if the bands do not match this repository.

## Related config

- `high_lines`, `high_files`, `small_lines`, `small_files`
- default off
