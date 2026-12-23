# Security Policy

AIV Integrity Gate is Apache-2.0 licensed and is **not** an Apache Software Foundation
project. Please read this before reporting a vulnerability.

## Supported versions

Security fixes land on the latest `3.x` release. Upgrade to the newest 3.x patch release to receive a fix; earlier 3.x releases are not patched separately.

| Version | Supported | Notes |
| ------- | --------- | ----- |
| 3.x (latest patch) | Yes | Fixes ship as a new 3.x release on GitHub Releases, Maven Central and GHCR. |
| 2.x | No | End of life since 3.0.0. Upgrade to 3.x. |
| < 2.0 | No | End of life. |

**End-of-life rule:** when a new major line ships, the previous major line stops receiving security fixes. A major line that needs a longer support window will be announced in `CHANGELOG.md` before its release.

## Reporting a vulnerability

**Do not open a public issue for a security problem.** Public issues disclose the
flaw before a fix exists.

Report privately through GitHub's security advisory workflow:

1. Go to the repository's **Security** tab.
2. Choose **Report a vulnerability** (GitHub Private Vulnerability Reporting).
3. Describe the issue, the affected version, and a minimal reproduction.

If you cannot use GitHub advisories, email **vaquar.khan@gmail.com** with `AIV SECURITY`
in the subject line.

### What to include

- The gate, plugin, or CLI path affected, and the version or commit.
- A minimal reproduction: the diff, config, or input that triggers the issue.
- The impact you observed (for example: arbitrary file read, command execution,
  secret disclosure, denial of service).

### What to expect

AIV is maintained by one person, so these are targets, not contractual SLAs:

- Acknowledgement within 5 business days.
- An assessment of severity and affected versions within 14 days of acknowledgement.
- For a confirmed high or critical issue, a fixed release as soon as one is ready, typically within 30 days.
- A coordinated fix and release before public disclosure. Credit is given to the
  reporter unless you ask to stay anonymous.

## Scope and threat model

AIV runs deterministic checks over a pull-request diff and, optionally, calls
external tools or an LLM adapter. The parts of the threat model most relevant to
reporters:

- **Untrusted diffs and files.** AIV reads changed files and raw diff text from a
  PR. Treat any parsing or path-handling flaw that lets a crafted diff escape the
  workspace, read outside it, or execute code as in scope.
- **Plugin and external-tool execution.** Gates that shell out to external tools
  (the `external` gate, linters, scanners) run with the permissions of the AIV
  process. See [docs/PLUGIN-SECURITY.md](docs/PLUGIN-SECURITY.md) for the plugin
  trust boundary and how to sandbox third-party gates.
- **LLM adapters (JEV / Bedrock).** The optional Bedrock adapter sends diff content
  to a model endpoint. Report any path that leaks credentials or exfiltrates data
  beyond the configured endpoint.

Out of scope: findings that require already having write access to the AIV host or
its configuration, and the inherent fact that a reviewer can choose to ignore an
advisory finding (that is by design; AIV flags, humans decide).

## Handling secrets

AIV's `security` gate is a lightweight tripwire, not a secret scanner. Pair it with
a dedicated scanner (for example gitleaks) via the `external` gate. Never commit real
credentials to reproduce a report; redact them or use a synthetic example.
