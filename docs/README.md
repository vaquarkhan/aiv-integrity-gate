# AIV documentation

## Learn the product

1. **[Local product site](index.html):** current authority model, measured funnel, install commands, GitHub surfaces, and evidence limits.
2. **[Frozen 100-PR benchmark](benchmark/):** selection, routing, compression, exact review evidence, JEV calibration, and limits.
3. **[93-slide evidence deck](slides/):** end-to-end product, implementation, operations, and 30-day adoption plan.
4. **[Quick start](TUTORIAL.md):** build current source, choose a profile, run locally and in strict CI.
5. **[Hello World](HELLO-WORLD.md):** a complete lab exercising every gate one by one.
6. **[Gate map](GATES.md):** open one gate without walking the whole lab.
7. **[Module adoption guide](MODULE-ADOPTION-GUIDE.md):** which modules/gates are mandatory, optional, advisory, or standalone.
8. **[Architecture](ARCHITECTURE.md):** all 32 projects, 23 gates, and the runtime, trust, evidence, routing, and integration flows.
9. **[Article](blog/AIV-VERIFIABLE-CHANGE.md):** long-form problem, design, lessons, and adoption narrative.
10. **[Roadmap](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/README.md#roadmap):** future work only. Shipped gates and contracts are not repeated there.

## Operate AIV

| Guide | Purpose |
|-------|---------|
| [Configuration](DEVELOPER-CONFIGURATION.md) | every gate/global key/default |
| [Deployment](DEPLOYMENT.md) | local/CI/jar/Action/permissions/evidence |
| [Pre-commit](PRE-COMMIT.md) | staged change workflow |
| [MCP / verify](MCP.md) | strict schema-v2 machine contract |
| [AGENTS.md](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/AGENTS.md) | contributor-agent pre-PR `aiv verify` instructions |
| [AI-DLC](AIDLC.md) | advisory/fail-closed sensors and plugin |
| [CI snippets](CI-SNIPPETS.md) | GitLab/Azure/pre-push examples |
| [Evidence and proposals](EVIDENCE-AND-PROPOSALS.md) | audit/report/proposal operations, including `aiv attest` |
| [Triage product](TRIAGE-PRODUCT.md) | replay a pull-request policy before automating it |
| [Triage replay](TRIAGE-REPLAY.md) | snapshot, replay, readiness labels, and approved label apply |
| [Security gate](PLUGIN-SECURITY.md) | secret tripwire configuration |

## Build and extend

| Guide | Purpose |
|-------|---------|
| [Developer guide](DEVELOPER-GUIDE.md) | build/test/add gate/rule pack |
| [Maven/version](MAVEN-VERSION.md) | artifact coordinates and release version |
| [Releasing](RELEASING.md) | release runbook, failure recovery, internal build and rollback |
| [Why not PMD/Semgrep](WHY-NOT-PMD-SEMGREP.md) | complementary positioning |
| [Pipeline with advisory review](pipeline-aiv-copilot.md) | deterministic first, model advice second |
| [Documentation map](DOCUMENTATION-MAP.md) | public docs vs examples/generated/internal evidence |

## Product/evidence assets

- [Generated diagrams](https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/docs/images)
- [Module READMEs](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/aiv-api/README.md): every `aiv-*` module has a detailed guide.

## Specialized examples

- [Airflow rule-pack tutorial](AIRFLOW-TUTORIAL.md): one framework example, not the product identity.
- [AI-DLC integration source](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/integrations/aidlc/README.md).
- [Consumer example project](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/example-project/README.md).

**Author:** Viquar Khan
