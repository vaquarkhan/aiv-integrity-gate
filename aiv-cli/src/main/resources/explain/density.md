# Gate: `density`

## Why it exists

Flags changed files with unusually little information in them: Shannon character entropy below a threshold for configured file types, and, for Java, a low logic density ratio (LDR) of control flow to declarations. It is a heuristic reviewer aid: advisory (`severity: warn`) in the zero-config defaults and in the presets that enable it, and off in the `minimal`, `oss-maintainer`, `asf` and `airflow` presets. It does not judge who or what wrote the change.

## Rules

- `density.entropy`: character entropy of a file of at least `entropy_min_bytes` is below the effective threshold (`entropy_threshold`, lowered for non-Java and small files, never below 2.5).
- `density.ldr`: a Java file's logic density is below `ldr_threshold`. Files with only interfaces are not flagged.

## When a finding is legitimate

DTO layers, generated stubs, data holders and lookup tables can have little control flow or low entropy by design. Use `exclude_paths`, raise or disable a threshold, or rely on the refactor exemption for files that shrink by at least `refactor_net_loc_threshold` lines.

## How to fix

- Check whether the file is scaffolding that should carry real validation or domain logic.
- If the content is correct as written, exclude the path or tune the threshold rather than adding noise to raise the score.

## Related config

- `ldr_threshold`, `entropy_threshold`, `entropy_min_bytes`, `refactor_net_loc_threshold`, `trusted_authors` (signed commits only), `file_extensions`
