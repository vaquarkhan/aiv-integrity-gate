# Deterministic AIV gate followed by advisory model review

Use deterministic evidence first, then spend model/human judgement on a change that cleared the objective boundary.

![AIV deployment topology](images/aiv-deployment-map.svg)

**Figure 1: CI is the trust boundary.** AIV pins/freeze policy, runs objective gates, and publishes machine evidence. A successful workflow can trigger an advisory model review. The model never changes the AIV verdict.

## Workflow

```text
Pull request
  -> AIV gate, 23 gates as configured
       -> hard findings can fail the check
       -> advisory findings stay on the receipt
       -> optional labels: aiv:findings and aiv:review-<tier>
       -> text report, job summary and findings comment (this repository's aiv.yml);
          JSON, SARIF and audit outputs when the command adds them
  -> success event
       -> Copilot or another model review (advisory)
       -> default: a writer applies ai-review-requested
       -> AIV_COPILOT_MODE=auto reviews every passing pull request
  -> human merge decision
```

## Why this order

- Deterministic defects do not need model tokens or judgement.
- A model can focus on intent, architecture, maintainability, and surprising interactions.
- Branch protection receives a reproducible hard result.
- Advisory findings/model comments remain visible without pretending to be objective blockers.

## AIV command with machine-readable outputs

This repository's own `aiv.yml` writes a text report, the job summary and the deterministic-findings comment. To keep JSON and SARIF evidence for the model review or code scanning, run:

```bash
java -jar aiv-cli.jar --workspace . --diff origin/main --head HEAD \
  --require-trusted-config --output-json aiv-report.json --output-sarif aiv-results.sarif
```

## Repository workflows

- `.github/workflows/aiv.yml`: builds source, runs the strict gate, uploads `aiv-report.txt`, writes the job summary, and fails closed. On same-repository pull requests it passes `--comment-deterministic-findings`, so the CLI keeps one marker comment with the failed findings, updates it on each push and deletes it when no findings remain. Fork pull requests get a read-only token and no comment. It does not write JSON, SARIF or an audit log.
- `.github/workflows/copilot-review.yml`: listens for successful AIV workflow completion and requests advisory Copilot review. Default `AIV_COPILOT_MODE` is `label`. `ai-review-requested` starts the review. Removing the label stops later re-reviews. `AIV_COPILOT_MODE=auto` reviews every pull request that passes AIV. A live request needs a licensed repository token. The AIV verdict does not depend on that call.

All third-party Actions are pinned to immutable commit SHAs. The model-review workflow catches permission/configuration failures as advisory warnings rather than merge blockers.

## Separation of responsibilities

| Concern | Owner |
|---------|-------|
| parse/import/package/test/security/design facts | AIV or trusted analyzer |
| policy immutability and evidence digest | AIV CLI |
| contextual judgement | Copilot/other reviewer |
| workflow ordering | GitHub Actions/orchestrator |
| final acceptance | maintainers/branch protection |

## What to measure

Track findings acted on, false-positive labels, review time spent on basic facts, and model comments that found non-deterministic issues. Do not claim a savings percentage without a measured labeled cohort.

**Author:** Viquar Khan
