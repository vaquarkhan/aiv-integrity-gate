# Gate: `deadcode`

## Why it exists

Flags commented-out code added by a change. Old implementations left in comments hide the real diff.

## When a finding is legitimate

A run of commented statements, assignments, or blocks. Prose comments, TODOs, shebangs, URLs, and JavaDoc are ignored.

## How to fix

Delete the commented-out code, or raise `min_lines` if the repository keeps short commented examples.

## Related config

- `min_lines` default 3
- default off; set `enabled: true` and keep `severity: warn` until calibrated
