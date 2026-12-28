# Gate: `invariant`

## Why it exists

Blocks objective text artifacts that should never reach mainline: unresolved merge state, placeholder markers, agent edit-paste artifacts, hidden Unicode and tests that cannot fail.

## Rules

- `invariant.merge-conflict`: `<<<<<<<` / `=======` / `>>>>>>>` conflict blocks.
- `invariant.placeholder`: a configured marker (default `TBD`, `FIXME`, `XXX`) inside a comment on an added line. Markers in string literals, quoted markers and lower-case `xxx` are not findings.
- `invariant.ai-edit-artifact`: elision lines, SEARCH/REPLACE blocks, assistant chatter, and apply_patch envelopes (`*** Begin Patch`, `*** End Patch`, `*** Update/Add/Delete File:`) in code files (not Markdown or other prose). Production files are checked including string literals; in test files, string literals are ignored and comments are still checked.
- `invariant.ai-provenance`: attribution or trailer text pasted into source.
- `invariant.placeholder-test`: tautologies such as `assertTrue(true)` in test files.
- `invariant.hidden-unicode`: zero-width, bidi control or tag characters on added lines.
- Others: `invariant.review-instruction-change` (edits to agent or review instruction files), `invariant.unexpected-gitlink` (unapproved submodule pointers), and team patterns from `extra_artifact_patterns`.

## Scope

Checks run on the added lines of the diff, with string literals and comments masked as each rule requires, so pre-existing markers in a touched file are not re-flagged. When no line-level diff is available (for example a request with file contents only), the whole changed file is checked.

## Default behavior

On and blocking with no config file. Every shipped preset enables it: blocking in `minimal`, `java-ci` and `agent-paste-strict`, advisory (`severity: warn`) in `oss-maintainer`, `asf` and `airflow`. Turn off one rule with `disabled_rules` (for example `[placeholder]`), or set `severity: warn` for a calibration period.
