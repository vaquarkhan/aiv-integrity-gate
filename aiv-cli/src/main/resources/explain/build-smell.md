# Gate: `build-smell`

## Why it exists

Flags build edits that pin a developer machine or an unpinned container image.

## When a finding is legitimate

An added Dockerfile, Maven, Gradle, or CI line with `/Users`, `/home`, a drive path, a non-schema URL, or `FROM image:latest`.

## How to fix

Use a pinned image tag or digest, and replace machine paths with repository-relative paths.

## Related config

- no extra keys
- default off; keep advisory until calibrated
