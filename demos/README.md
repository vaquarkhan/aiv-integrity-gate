# AIV demos

Everything you need to see AIV work and to copy a policy into your own repo.
Four demos, from a two-file smoke check to complete drop-in configs for Apache
Airflow and Apache Iceberg. Everything runs offline in about a minute. Nothing
here needs GitHub, a network, or an Airflow / Iceberg build.

| Demo | What it is | Start here |
| --- | --- | --- |
| [`airflow/`](airflow/) | Ready-to-use policy for an Airflow (Python) repo + a sample slop PR | [airflow/README.md](airflow/README.md) |
| [`iceberg/`](iceberg/) | Ready-to-use policy for an Iceberg (Java, ASF) repo + a sample slop PR | [iceberg/README.md](iceberg/README.md) |
| [`iceberg/proof-1yr/`](iceberg/proof-1yr/) | 23-gate 1-year Apache Iceberg benchmark proof (3,767 PRs: 17 blocked, 3,549 passed) | [iceberg/proof-1yr/README.md](iceberg/proof-1yr/README.md) |
| [`public-seed/`](public-seed/) | Smallest possible PASS/FAIL fixture pack (two files) | [public-seed/README.md](public-seed/README.md) |
| [`triage/`](triage/) | A captured PR snapshot for the offline triage replay | see below |
| [`planned-benchmarks/`](planned-benchmarks/) | Planned 10,000-PR independent holdout (15 repos) + 1,000-case mutation corpus manifest | [planned-benchmarks/README.md](planned-benchmarks/README.md) |

## 23-gate benchmark proofs

Both Apache Iceberg and Apache Airflow have published 23-gate benchmark runs with per-PR receipts:

- **Apache Iceberg (1-year, 3,767 PRs):** [`demos/iceberg/proof-1yr/`](iceberg/proof-1yr/) and the [live Iceberg report](https://vaquarkhan.github.io/aiv-integrity-gate/iceberg-proof/) : 17 blocked, 3,549 passed, 171 unscored, 30 errors.
- **Apache Airflow & multi-project stored patches (2,098 files, 1,219 Airflow):** [live 23-gate benchmark](https://vaquarkhan.github.io/aiv-integrity-gate/benchmark/): 71 blocked, 1,801 passed, 181 unscored, 45 errors (Airflow subset: 51 blocked, 1,014 passed, 118 unscored, 36 errors).

## Live demo repository

[vaquarkhan/aiv-airflow-bench](https://github.com/vaquarkhan/aiv-airflow-bench) runs AIV on real pull requests: one trigger PR and one clean PR per gate, plus an AI slop round with Copilot code review requested after AIV. Every PR shows the check, labels, a findings comment, and a table of all gate results. Results: [bench lab](https://vaquarkhan.github.io/aiv-integrity-gate/bench-lab/). How AIV fits next to GitHub, PMD, CI, Copilot and Apache Magpie: [comparison](https://vaquarkhan.github.io/aiv-integrity-gate/compare/).

## Start here: the problem

Open-source maintainers are drowning. The volume of pull requests keeps rising,
a growing share is AI-assisted, and a lot of it is low-value: placeholder names
left in, old code commented out instead of deleted, edit-tool artifacts like
`// ... existing code unchanged ...` pasted into source, a hardcoded path from
someone's laptop, a one-word title, no test. Reviewer time is the scarce
resource, and today the only way to find these is to read every PR by hand.

The maintainers of large Apache projects have said this out loud (see the Iceberg
dev-list thread on AI-generated contributions). They do not want a tool that
accuses contributors of using AI, and they do not want a bot that auto-closes
PRs. They want to spend their limited review time on the PRs that deserve it.

## What AIV does (and does not do)

AIV reads a pull request's diff and runs **deterministic** gates: objective,
mechanically verifiable checks that produce the same result every time and cite
the exact file and line. It then **flags** objective findings, **labels** the PR
with neutral labels (`aiv:findings`) that describe the evidence and never the
author, and **categorizes** the change so it can be routed into a queue. Then a
**human decides**.

AIV deliberately does **not** decide whether a human or an AI wrote the code,
does **not** auto-close anything, and does **not** block a merge until *you* have
calibrated a specific rule on *your* history. Every gate in these demos starts
**advisory** (`severity: warn`); you promote a rule to `fail` only after it has
produced zero false positives on 90 days of your own merged PRs. You earn
blocking, you do not start there.

## All 23 gates are configured

The `airflow/` and `iceberg/` configs each list **every one of the 23 gates**
explicitly, enabled or off, so nothing inherits a surprise default. They do not
*enable* all 23 at once on purpose: the Airflow (Python) config turns the
Java-only gates off, and the Iceberg (Java) config turns the Python rule pack
off. To exercise all gates hands-on with one example each, use the
[Hello World lab](../docs/HELLO-WORLD.md); for the full per-gate reference, see
the site's Gates pages (`docs/gates/`).

## How it works, in four steps

1. **Install a policy.** Copy one of the demo `.aiv/config.yaml` files to
   `<your-repo>/.aiv/config.yaml` and commit it to your default branch. The
   policy is read from the protected base branch, so a PR cannot weaken the
   policy that judges it.
2. **Run on the diff.** In CI (the GitHub Action) or locally, AIV reads the
   complete base-to-head diff and runs each enabled gate.
3. **Emit evidence.** AIV writes a required-check result, JSON evidence, SARIF
   for code scanning, and optional PR labels/comments.
4. **A human reviews** the labeled, categorized queue and decides.

## See it run

Download the published `3.0.4` jar from Maven Central, then run a demo:

```bash
curl -fsSL -o aiv-cli.jar "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.4/aiv-cli-3.0.4.jar"
java -jar aiv-cli.jar --version
AIV_JAR="$PWD/aiv-cli.jar" bash demos/airflow/run-demo.sh
AIV_JAR="$PWD/aiv-cli.jar" bash demos/iceberg/run-demo.sh
```

Expected: `aiv-cli 3.0.4`.

To build the same jar from this source tree instead:

```bash
mvn -pl aiv-cli -am package -DskipTests        # -> aiv-cli/target/aiv-cli-<version>.jar
cd demos/airflow && ./run-demo.sh              # or .\run-demo.ps1 on Windows
cd ../iceberg   && ./run-demo.sh
```

Each run prints a per-gate verdict and writes full `demo-report.json` evidence.
The two walkthrough READMEs explain every line of output and why a reviewer
cares. The sample PRs are deliberately full of slop, so both reports light up; a
clean PR produces no findings.

### The smaller demos

- **`public-seed/`** is the minimal smoke check: a clean file that passes and two
  files that fail (a conflict marker / AI elision, and a fake credential). Use it
  when you want a two-file sanity check without a stack-specific config.
- **`triage/airflow-like-snapshot.json`** is a captured set of pull requests for
  the offline triage replay (`aiv triage`), which categorizes and prioritizes a
  whole queue without calling GitHub. See [docs/TRIAGE-REPLAY.md](../docs/TRIAGE-REPLAY.md).

## How this helps you get adopted

- **Reviewer time goes to the right PRs.** The queue arrives labeled and
  categorized. Obvious "clean this up first" PRs are handled before a human
  spends attention on them; clean PRs flow straight through.
- **No false accusations, no auto-closing.** Neutral, evidence-based labels keep
  contributors on side.
- **Trust is earned, not assumed.** Advisory-by-default plus per-repo calibration
  means AIV cannot cause a wave of false blocks on day one.
- **One receipt.** The `external` gate folds tools you already trust (ruff,
  gitleaks, Checkstyle, ...) into the same AIV evidence.

## Where to go next

- Gate catalog and per-gate reference: the site's **Gates** pages (`docs/gates/`).
- Learn every gate hands-on: [docs/HELLO-WORLD.md](../docs/HELLO-WORLD.md).
- Airflow calibration method: [docs/AIRFLOW-TUTORIAL.md](../docs/AIRFLOW-TUTORIAL.md).
- Narrow ASF starting point: `aiv init --preset asf`.
