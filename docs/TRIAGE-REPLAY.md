# Triage replay

AIV Triage is an offline policy replay tool for pull-request operations. It answers a concrete question
before a repository enables automation:

> What would this policy have proposed for our saved PR history, and why?

Replay does not call GitHub, use a model, read environment variables, comment, label, draft, close, assign,
or rerun CI. Every replay result says `mode: dry-run` and `side_effects: []`. Capture is a separate
read-only command, `aiv triage snapshot`, that writes the snapshot file replay consumes.

For the product model, evidence and non-goals, see [TRIAGE-PRODUCT.md](TRIAGE-PRODUCT.md).

## Quick start

Build the current CLI jar:

```bash
mvn -q -pl aiv-cli -am package
```

Replay the included demonstration snapshot using the starter policy:

```bash
java -jar aiv-cli/target/aiv-cli-<version>.jar triage replay \
  --input demos/triage/airflow-like-snapshot.json \
  --policy presets/triage/oss-maintainer.yaml \
  --output-json triage-result.json \
  --output-markdown triage-result.md
```

The demonstration proposes three different outcomes:

- draft a PR with failed required CI
- hold a large newcomer change without an accepted issue
- mark a clean external PR ready for maintainer review

## Command contract

```text
aiv triage snapshot --repo <owner/name> --output <snapshot.json> \
  [--token-env GITHUB_TOKEN] [--api-base <url>] [--state open|closed|all] \
  [--limit N] [--as-of <RFC-3339>] [--accepted-label <name>]

aiv triage replay --input <snapshot.json> --policy <policy.yaml> \
  --output-json <result.json> --output-markdown <result.md> [--as-of <RFC-3339>]

aiv triage readiness --input <aiv-report.json> --output-json <readiness.json>

aiv triage apply --input <aiv-triage-result.json> --repo <owner/name> \
  --approve-labels [--token-env GITHUB_TOKEN] [--api-base <url>]
```

`readiness` is local. It maps gate findings to `aiv:review-ready`, `aiv:needs-intent`, `aiv:needs-tests`, `aiv:needs-issue`, or `aiv:needs-fix`. A report with no findings that says `fully_checked: false` gets `aiv:review-ready-with-gaps` instead of `aiv:review-ready`: something AIV could not verify (an unverified file, a missing external tool, an unreachable registry) still needs a human. The readiness JSON copies `fully_checked` and the report's `not_checked` list.

`apply` requires `--approve-labels` and writes only label actions. It skips close, draft, rebase, and hold proposals.

Replay requires `--input`, `--policy`, `--output-json`, and `--output-markdown`. `--as-of` replaces the snapshot capture time for deterministic stale
draft evaluation. The command rejects every normal gate option, including GitHub publication options.

Exit code 0 means replay completed. It does not mean a PR is ready or that an action was performed. Exit
code 2 means the command, input schema or policy schema was invalid.

## Snapshot requirements

The root schema must be `aiv-triage-snapshot/1`. Snapshot data is supplied by a separate capture step
(`aiv triage snapshot`), not fetched during replay. Capture fills identity, size, observed check-run
counts, merge conflict, commits behind base, CI-definition paths, and whether the body links an issue.
It omits review-thread and maintainer-engagement facts (those need GraphQL) and omits `issue.accepted`
unless `--accepted-label` is set. An unreadable issue is left unset rather than recorded as unaccepted.
`author.prior_merged_prs` is filled from GitHub search when that call succeeds; a failed search leaves
the fact unset so newcomer rules skip instead of guessing.
A missing optional field is skipped, never guessed. Capture of a repository with no matching pull
requests writes an empty `pull_requests` list; replay accepts that snapshot and proposes no actions.
The snapshot understands the following data:

| Area | Fields | Why it matters |
|---|---|---|
| PR | number, title, body, draft, labels, timestamps | identify the proposal and replay point |
| Author | association, prior merged PRs, open PRs, failing open PRs, last activity | route newcomers, caps, stale drafts |
| Checks | required failures, missing required checks, conflicts | draft or request a rebase |
| Review | unresolved threads, maintainer engagement | readiness and stale-close protection |
| Branch | commits behind base | request rebase |
| Issue | linked and accepted | require maintainer permission for a large newcomer change |
| CI | CI definition touched | require maintainer CI approval |
| Files | count and changed lines | size threshold |

A missing optional field is never treated as false or zero. A rule needing it is skipped and the Markdown
report names the unavailable fact.

## Starter policy

`presets/triage/oss-maintainer.yaml` implements portable rules found in the maintainer evidence:

| Rule | Proposed action |
|---|---|
| More than three failing open PRs from an external author | close proposal |
| More than five open PRs from an external author | hold proposal |
| Draft inactive for seven days without maintainer engagement | close proposal |
| Required CI failed or missing | draft proposal and remove ready label |
| Conflict or more than 100 commits behind base | request rebase and remove ready label |
| Unresolved review thread | hold review and remove ready label |
| External PR changes CI definitions | require maintainer CI approval |
| Newcomer change of 500+ lines without accepted issue | require maintainer permission |
| All supplied readiness facts clear | mark ready proposal |
| Author opened more PRs than `max_recent_prs` inside `recent_prs_hours` | hold proposal; starter policy leaves this rule disabled |

Change thresholds and labels for the repository. Replay before a team enables any live workflow.

## Outputs

The JSON result uses `aiv-triage-result/1` and contains:

- snapshot and policy SHA-256 digests
- the evaluation timestamp
- facts used for every PR
- skipped rules and unavailable facts
- ordered proposals, their action IDs and evidence
- `mode: dry-run` and an empty `side_effects` array

The Markdown output is derived from the same result. It is intended for maintainer review, not as a bot
comment.

## Run on a schedule

[`presets/triage/aiv-triage-schedule.yml`](../presets/triage/aiv-triage-schedule.yml) runs capture and
replay every Monday (and on manual dispatch) with the released CLI from Maven Central:

1. Copy `presets/triage/oss-maintainer.yaml` to `.aiv/triage-policy.yaml` on the default branch.
2. Copy the workflow to `.github/workflows/aiv-triage.yml`.
3. Read the proposals in the run's job summary, or download the `aiv-triage` artifact.
4. Only after reviewing several runs, set the repository variable `AIV_TRIAGE_APPLY_LABELS` to `true` to
   apply the label subset. Close, draft, rebase, and hold proposals are still never applied.

## What comes next

Replay still does not execute actions. Capture is read-only. `aiv triage apply --approve-labels` can
apply the label subset after a human approves that file. Close and draft stay unapplied. A later live
integration for those actions must still be a separate opt-in capability with:

1. historical replay and action-precision evidence
2. a human approval queue for draft, close, label and status actions
3. explicit GitHub write permissions only after a project enables them

This separation lets a team prove policy behaviour before it grants automation the ability to affect
contributors.
