---
title: AIV Integrity Gate
description: Deterministic evidence for agent-generated change.
permalink: /START.html
---

<div class="aiv-hero">
  <p class="aiv-kicker">Start with the problem</p>
  <p class="aiv-lede">A pull request should reach a reviewer only after the objectively broken parts have a checkable verdict. AIV does that check. A person still decides the merge.</p>
  <div class="aiv-actions">
    <a class="aiv-btn aiv-btn-benchmark" href="index.html#problem">Read the problem</a>
    <a class="aiv-btn" href="gates/index.html">See the 23 gates</a>
    <a class="aiv-btn" href="tutorials/index.html">Tutorials</a>
    <a class="aiv-btn" href="guide/index.html">All docs</a>
  </div>
</div>

## The problem

Coding agents can open more changes than a reviewer can inspect. Some of those changes are broken in a way a machine can prove: a merge conflict left in the file, a pasted edit block, a test with no assertion, source that does not parse, or a credential on an added line. Other changes need judgment. If both kinds share one queue, reviewers spend time on defects that should already have a finding.

AIV reports those checkable facts. It does not guess whether a model wrote the code.

## What AIV is

AIV is a Java 17 command-line gate. The same engine runs locally, in CI, and from an agent. It reads the diff, freezes policy from the protected branch, runs the enabled gates, and returns one verdict. Hard findings can block CI. Review signals stay advisory unless the repository promotes them. AIV does not close the pull request.

## End to end

Git supplies the change. The maintainer configures the 23 gates. AIV pins that policy, runs the enabled checks, and returns one verdict. A person decides the merge.

![AIV value flow](images/aiv-value-flow.jpg)

**Figure 1: The short flow.** Changed files enter the gates. A pass continues CI. A hard finding fails the AIV check; it blocks merge only when branch protection or a ruleset requires that check. The five gates in this older picture are the example path. The current product has 23 gates, and a person still decides the merge.

![AIV pipeline flow](images/fig-pipeline-flow.svg)

**Figure 2: The run flow.** Git diff and base-ref policy enter the orchestrator. Hard findings can block CI. Advisory findings stay on the report.

![AIV end to end](images/aiv-end-to-end.svg)

**Figure 3: Who interacts, and what each step does.** The author or agent opens the change. Git supplies the base commit, head commit, and diff. The maintainer turns the 23 gates on, off, fail, or warn. Laptop or CI runs the same jar. AIV pins policy and returns one receipt. The reviewer merges, asks for a fix, or closes.

## Architecture

1. Take the change between a base commit and the head commit.
2. Pin `.aiv/` from one commit on the protected branch.
3. Run the enabled gates against that frozen policy.
4. Apply the repository severity, baseline, and suppressions.
5. Publish one receipt: terminal text, JSON, and SARIF.

![AIV complete architecture](images/aiv-architecture.svg)

**Figure 4: One engine, multiple delivery surfaces.** Developers, CI, agents, AI-DLC, and policy hosts call the same gate engine. AIV freezes policy before evaluation and publishes one result to human, machine, GitHub, and audit surfaces.

![AIV immutable policy flow](images/aiv-trust-evidence.svg)

**Figure 5: The proposed change cannot replace its own rules.** AIV pins one policy commit, freezes its `.aiv` tree, evaluates against that snapshot, and binds the same commit and bytes into evidence and audit metadata.

## The 23 gates

The current product ships **23 gate ids**. With no config file, ten run: five block (`syntax`, `invariant`, `dependency`, `package-existence`, `security`) and five are advisory (`test-adequacy`, `design`, `density`, `cohesion`, `duplication`). The other thirteen, including the five later advisory gates `deadcode`, `build-smell`, `tangled-change`, `review-effort`, and `change-category`, stay off until the repository enables them. A config file that omits a gate uses a different fallback, in which `security` is off; see [which gates run by default](DEVELOPER-CONFIGURATION.md#default-gates).

![AIV complete gate catalog](images/aiv-gate-catalog.svg)

**Figure 6: All 23 gates, grouped by evidence job.** Change-integrity and behavioral gates supply the strongest blocking candidates. Review-focus gates stay advisory. Triage and policy gates label or order the queue. They do not decide the merge. Every result carries a stable rule id and severity.

Open [the gate page](gates/index.html) for the full list and a copy-paste config.

## Try it

1. [Tutorials](tutorials/index.html)
2. [Hello World](HELLO-WORLD.md)
3. [Airflow and Iceberg demos](DEMOS.md)
4. [Deployment](DEPLOYMENT.md)

## Benchmark

Read the numbers after the product. Both Apache Iceberg and Apache Airflow have 23-gate benchmark runs with `aiv-cli 3.0.1` plus the calibration fixes:

- **Stored-patch corpus (Airflow + others):** **2,098** files (**1,219** Apache Airflow), **71** blocked, **1,801** passed, **181** unscored, **45** errors. Before the fixes, `aiv-cli 3.0.0` blocked 96.
- **Apache Iceberg (1-year PR history):** **3,767** PRs (**3,113** human scored), **17** blocked, **3,549** passed, **171** unscored, **30** errors. See the [Iceberg 1-year report](iceberg-proof/index.html) and [`demos/iceberg/proof-1yr/`](https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/demos/iceberg/proof-1yr).
- **Apache Airflow (6-month PR history):** **9,375** PRs (**7,049** human scored), **238** blocked, **7,888** passed, **915** unscored, **334** errors. No calibration pass yet, so the blocks have not been reviewed one by one. See the [Airflow 6-month report](airflow-proof/index.html) and [`demos/airflow/proof-6mo/`](https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/demos/airflow/proof-6mo).

The separate **15,575** Airflow count is a metadata census with no patch bytes, so AIV did not score those rows.

<div class="aiv-kpis">
  <a class="aiv-kpi hot" href="benchmark/index.html"><span class="num">2,098</span><span class="lbl">stored patch files executed</span></a>
  <a class="aiv-kpi hot" href="benchmark/results.html"><span class="num">71</span><span class="lbl">blocked by a hard finding</span></a>
  <a class="aiv-kpi" href="benchmark/index.html"><span class="num">1,801</span><span class="lbl">passed. 181 unscored. 45 errors</span></a>
  <a class="aiv-kpi" href="benchmark/index.html"><span class="num">1,219</span><span class="lbl">Airflow patch files inside the 2,098-file run</span></a>
</div>

## Where to go next

<div class="aiv-cards">
  <a class="aiv-card hot" href="tutorials/index.html"><span class="step">Start</span><h3>Tutorials</h3><p>Ordered guides for a first run.</p></a>
  <a class="aiv-card hot" href="gates/index.html"><span class="step">Gates</span><h3>All 23 gates</h3><p>What each gate checks, and a config you can copy.</p></a>
  <a class="aiv-card" href="DEMOS/"><span class="step">Demos</span><h3>Airflow and Iceberg</h3><p>Ready configs and a sample run.</p></a>
  <a class="aiv-card" href="ARCHITECTURE/"><span class="step">Design</span><h3>Architecture</h3><p>One engine, the delivery surfaces, and how policy is pinned.</p></a>
  <a class="aiv-card" href="benchmark/index.html"><span class="step">Measured</span><h3>Benchmarks</h3><p>Iceberg 1-year, Airflow 6-month, 2,098-file corpus, and Bench Lab.</p></a>
  <a class="aiv-card" href="airflow-benchmark/index.html"><span class="step">Story</span><h3>Walkthrough</h3><p>Problem, dataset, method, catches, and proof.</p></a>
  <a class="aiv-card" href="slides/index.html"><span class="step">Slides</span><h3>Presentation deck</h3><p>The earlier 18-gate deck, plus the addendum for the five later gates.</p></a>
  <a class="aiv-card" href="guide/index.html"><span class="step">Docs</span><h3>All documentation</h3><p>Gates, config, deployment, and architecture.</p></a>
  <a class="aiv-card" href="HELLO-WORLD/"><span class="step">Tutorial</span><h3>Hello World</h3><p>Every gate, one by one, on a small example.</p></a>
  <a class="aiv-card" href="dashboard/index.html"><span class="step">Dashboard</span><h3>Run dashboard</h3><p>Sample data by default, or live AIV runs.</p></a>
</div>

## Integrate

<div class="aiv-cards">
  <a class="aiv-card" href="DEPLOYMENT/"><span class="step">Integrate</span><h3>Deployment and Action</h3><p>Run the gate in CI with the hardened GitHub Action.</p></a>
  <a class="aiv-card" href="PRE-COMMIT/"><span class="step">Integrate</span><h3>Pre-commit</h3><p>Check a change before it is committed.</p></a>
  <a class="aiv-card" href="MCP/"><span class="step">Integrate</span><h3>Strict verify</h3><p>The machine-readable contract for agents and hosts.</p></a>
  <a class="aiv-card" href="AIDLC/"><span class="step">Integrate</span><h3>AI-DLC sensor</h3><p>Use the gate as a phase sensor or plugin.</p></a>
  <a class="aiv-card" href="DEVELOPER-CONFIGURATION/"><span class="step">Integrate</span><h3>Configuration</h3><p>Policy files, severities, and rule settings.</p></a>
  <a class="aiv-card" href="EVIDENCE-AND-PROPOSALS/"><span class="step">Integrate</span><h3>Audit and proposals</h3><p>Evidence, reports, proposal operations, and voluntary attest.</p></a>
  <a class="aiv-card" href="TRIAGE-REPLAY/"><span class="step">Integrate</span><h3>Triage replay</h3><p>Capture pull-request history, replay a policy, and label what is ready for review.</p></a>
</div>

## Build and contribute

- [Developer guide](DEVELOPER-GUIDE/)
- [Module dependency architecture](ARCHITECTURE/#2-maven-project-and-module-dependency-architecture)
- [Documentation map](DOCUMENTATION-MAP/)
- [Tutorials index](tutorials/index.html)
- [Docs index](guide/index.html)
- [GitHub source](https://github.com/vaquarkhan/aiv-integrity-gate)

Apache-2.0 licensed. Author: Viquar Khan.
