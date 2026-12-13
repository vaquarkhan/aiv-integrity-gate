# Contributor agent instructions

Before opening a pull request, run a local `aiv verify` against the proposed change. AIV is deterministic and does not call a model.

```bash
java -jar aiv-cli.jar verify --workspace . < proposed.json
```

See [docs/MCP.md](docs/MCP.md) for the request shape.

## When the result is not review-ready

Stop and hand the change to a human if any of these are true:

- the description does not say why the change is needed
- the description does not say what was run, or how the change was tested
- a production change has no linked issue and the project requires one
- added tests do not assert, or changed tests never mention the changed production symbols
- an objective gate failed (conflict markers, parse errors, assertion-free tests)

Write the missing intent, tests, or issue link. Do not open a pull request to ask maintainers to finish that work.

## What AIV will not decide

AIV does not decide whether an edge-case fix is worth maintaining. That judgment stays with a human. A low-readiness result means the pull request is not ready for that judgment yet.

AIV does not detect which tool wrote a change. Disclosure is a project policy, not an authorship detector.

`aiv attest` can record a voluntary human-review statement bound to the `evidence_digest` from `aiv verify`. That record is tamper-evident. It is not proof of identity.
