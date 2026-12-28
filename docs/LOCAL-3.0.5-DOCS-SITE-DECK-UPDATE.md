# Local 3.0.5 candidate, evidence, site, and deck change ledger

> Historical record of the delivered local candidate. Since that delivery, 3.0.5 was published to GitHub and Maven Central, and these changes were integrated into the 3.0.6-SNAPSHOT development tree. The statements below describe the original delivery. In the integrated code, SWC parses TypeScript, TSX and JSX; plain JavaScript continues to use Node.

## Publication status

**Everything in this ledger is local and uncommitted. None of it is on GitHub.** No commit, push, pull request, issue, comment, label, release, Pages deployment, or AWS resource deployment was performed.

The published Maven release remains **3.0.4**. Version 3.0.5 is a local candidate used for validation. The local site must not be read as a published release announcement.

## Product and code changes

- Added review dispositions, pull-request facts, review-shape analysis, and a bounded run budget.
- Added one-finding advisory adjudication with explicit `hide_rules`, empty by default, bounded concurrency, and a total timeout.
- Added the Amazon Bedrock packet adapter path and tests. No Copilot model call was made.
- Added embedded SWC parsing for JavaScript, TypeScript, JSX, and TSX, plus bounded batch validation for Python and Go.
- Strengthened Java, Python, JavaScript, TypeScript, and Go import and package checks, including nested Java classes and local imports.
- Added comment and string masking, vendored placeholder handling, private-key body detection, and test-adequacy precision fixes.
- Added byte-accurate bounded Git capture and associated tests.
- Added GitHub disposition labels, sticky deterministic findings, Check behavior, finding ranking, and job-summary fallback for read-only fork tokens.
- Added report values for disposition, adjudication, coverage, and audit output.
- Updated action, pre-commit, version, notice, changelog, and developer configuration files for the local candidate.

## Validation and evidence changes

- Replayed a frozen, stratified 100-PR sample across 30 repositories.
- Corrected two merged agent PR ranges whose original merge base equalled head.
- Reconciled 5,759 raw advisories as 5,740 shape-hidden, 1 ticket-capped, 18 visible, and 0 hard.
- Recorded 71 normal review, 25 deep review, 2 waiting on CI, and 2 return to author.
- Recorded runtime p50 9.3 seconds, p95 31.4 seconds, and 87 of 100 fully checked.
- Persisted exact human-review evidence, duplicate-fact replay, independent packet labels, model scores, stability checks, and authority decisions in the external local study folder.
- Kept unrestricted model hiding disabled after one real weakened-test finding was misclassified.
- Calibrated hiding authority to `test-adequacy.assertion-free-test` and `security.assigned-secret`: 8 labelled noise findings hidden, 0 labelled real findings hidden.

## Documentation and local site changes

- Rewrote the local homepage around the deterministic funnel, 23 gates, one disposition, queue facts, rule-scoped JEV, GitHub surfaces, notifications, installation, and evidence limits.
- Replaced the benchmark headline with the frozen 100-PR study. Historical reports remain linked as regression evidence.
- Rewrote benchmark dataset and limits pages with the frozen protocol, language/repository mix, exact claim boundary, and next prospective proof.
- Updated README, architecture, gate map, documentation map, shadow-pilot plan, triage product contract, GitHub quick start, and developer configuration.
- Added public result JSON at `docs/data/funnel-100-latest.json`.
- Changed site navigation label from Slides to Deck.
- Replaced the obsolete five-gate addendum with v9 deck update history.
- Added browser-native Hello World, local install/run, GitHub CI, project configuration, and result-reading tutorials.
- Rendered maintained Markdown guides as styled HTML routes so every locally reachable documentation link opens in the browser.
- Added a 30-repository benchmark history with every selected PR, disposition, runtime, coverage, evidence count, language, and historical outcome.
- Added checked-in generator and drift validator scripts for the repository history, replay manifest, and public benchmark JSON.
- Published a replay manifest with the study JAR hash, 23 enabled gate IDs, 85 Phase 0 Git ranges, and 15 explicitly identified frozen fixtures.
- Corrected JEV documentation so <code>adjudicate</code> is the outbound-call activation switch and <code>hide_rules</code> controls ticket-hiding authority only.

## Visual changes

- Added the end-to-end AIV and Amazon Bedrock authority diagram.
- Added frozen funnel dashboard and language/repository charts.
- Added first-human-review waiting-time chart.
- Added GitHub PR evidence-surfaces diagram.
- Added notification and email-boundary diagram.
- Added a customer-facing sales value-flow graphic with the #StopBrokenPRs, #DeterministicFirst, #RouteReview, and #HumanMergeAlways tags.
- Replaced the screenshot-style frozen-study hero with a purpose-built proof graphic that separates measured values, evidence reconciliation, operational proof, and claim limits.
- Kept editable `.src.svg`, self-contained `.svg`, and reviewed `.png` together for each newly drawn diagram.
- Used official AWS Architecture Icons release **07312026** for the AWS authority diagram. The non-AWS diagrams use no AWS icons.

## Deck changes

- Superseded the stale 70-slide v7 and 90-slide v8 decks with `AIV-Integrity-Gate-Professional-93-slides-v9-final.pptx` and PDF.
- Added slides 91 through 93 for the sales promise and product tags, the real review-capacity problem and AIV solution, and a clean measured-proof graphic.
- Replaced hardcoded Maven patch versions in the primary install path and deck with runtime resolution from Maven Central metadata. Production guidance records the resolved version and checksum.
- Removed the obsolete LinkedIn PDF/PPTX deck pair and generated Python cache. The local site retains the latest three professional deck generations: v7, v8, and v9.
- Kept the 28.2 MB tracked benchmark evidence because it is the reproducibility source, not disposable cache. No frozen selection or historical report was deleted.
- Did not rerun or overwrite the frozen benchmark because the CLI engine, selection, policy, and pinned study JAR did not change during documentation work. The site now states this explicitly.
- Corrected 29% non-normal routing, 18 visible packets, 5,759 raw advisories, 5,740 shape-hidden findings, 8 of 15 noise findings hidden, 53.3% noise recall, and the 9-of-15 repository threshold result.
- Added slides 71 through 90 for frozen study design, language and repository coverage, routing, compression, waiting time, closed-without-review evidence, duplicate facts, JEV calibration, injection stability, all 23 gates, GitHub surfaces, notifications, Maven installation, local run, protected policy, GitHub Actions, PR experience, operations, 30-day adoption, and final resources.
- Rendered all 93 slides to PNG and visually reviewed the editable and newly added slides. Slides 76 and 77 were rebuilt as native editable content instead of embedding old slide screenshots.
- Corrected slide 61 so the title and subtitle no longer overlap the metric boxes.
- Added slide 71 and the Deck page map showing exactly where measured values, authority workflow, GitHub workflow, operations, and adoption appear.
- Corrected the routing graph so every bar stays inside its panel, preserved source-image aspect ratios, and moved slide content below title/subtitle boundaries.

## Validation already completed

- Full Maven reactor: `BUILD SUCCESS`.
- Test reports: 1,312, with 0 failures and 2 skips.
- JaCoCo line checks passed.
- Bedrock adapter unit tests: 10 passed.
- AIV self-verification passed with zero blockers before the final documentation pass.
- Study JAR SHA-256: `D5BCEE1F246277D1A2A1FE47694A7088282A87333FDE505EB63EE5C02948A33F`.
- Final post-funnel JAR SHA-256: `4F33BBDF8A333388651D2480D6A15914351D403BDAE9269EAA42C5D9647C25A7`.
- Completed a devil's-advocate pass, technical-writing/editorial pass, and semantic technical review. Corrected JEV data boundaries, CI pinning, PowerShell commands, tutorial sequencing, replay transparency, repository-history missing data, notification direction, and deck configuration examples.

## Local artifacts outside the repository

- Study evidence: `<external-study-folder>\AIV-holdout-benchmark\13-funnel-100\`.
- Deck source and rendering helpers: `<external-deck-folder>\build_deck_v8.py`, `render_deck_v8.ps1`, and `deck-v8-render\`.
- Final local deck: `<external-study-folder>\AIV-Integrity-Gate-Professional-93-slides-v9-final.pptx` and `.pdf`.

## Exact repository worktree inventory

The status marker is `M` for a tracked modification and `??` for an untracked local file or directory. This inventory was regenerated after the ledger itself was created.

```text
 M .pre-commit-hooks.yaml
 M CHANGELOG.md
 M NOTICE
 M README.md
 M action.yml
 M aiv-adapter-git/src/main/java/io/github/vaquarkhan/aiv/adapter/git/GitDiffProvider.java
 M aiv-adapter-git/src/test/java/io/github/vaquarkhan/aiv/adapter/git/GitDiffProviderTest.java
 M aiv-adapter-github/src/main/java/io/github/vaquarkhan/aiv/adapter/github/GithubChecksPublisher.java
 M aiv-adapter-github/src/main/java/io/github/vaquarkhan/aiv/adapter/github/GithubPrDeterministicFindingsPublisher.java
 M aiv-adapter-github/src/main/java/io/github/vaquarkhan/aiv/adapter/github/GithubPrReviewCommentsPublisher.java
 M aiv-adapter-github/src/main/java/io/github/vaquarkhan/aiv/adapter/github/GithubReviewTierLabelPublisher.java
 M aiv-adapter-github/src/test/java/io/github/vaquarkhan/aiv/adapter/github/GithubPrDeterministicFindingsPublisherTest.java
 M aiv-adapter-github/src/test/java/io/github/vaquarkhan/aiv/adapter/github/GithubReviewTierLabelPublisherTest.java
 M aiv-cli/src/main/java/io/github/vaquarkhan/aiv/cli/EvidenceCommands.java
 M aiv-cli/src/main/java/io/github/vaquarkhan/aiv/cli/JsonReportWriter.java
 M aiv-cli/src/main/java/io/github/vaquarkhan/aiv/cli/Main.java
 M aiv-cli/src/main/java/io/github/vaquarkhan/aiv/cli/VerifyCommand.java
 M aiv-cli/src/test/java/io/github/vaquarkhan/aiv/cli/JsonReportWriterTest.java
 M aiv-cli/src/test/java/io/github/vaquarkhan/aiv/cli/MainTest.java
 M aiv-cli/src/test/java/io/github/vaquarkhan/aiv/cli/VerifyCommandTest.java
 M aiv-core/src/main/java/io/github/vaquarkhan/aiv/core/InlineDisableFilter.java
 M aiv-core/src/main/java/io/github/vaquarkhan/aiv/core/Orchestrator.java
 M aiv-plugin-density/pom.xml
 M aiv-plugin-density/src/main/java/io/github/vaquarkhan/aiv/plugin/density/DensityGate.java
 M aiv-plugin-dependency/pom.xml
 M aiv-plugin-dependency/src/main/java/io/github/vaquarkhan/aiv/plugin/dependency/DependencyGate.java
 M aiv-plugin-design/pom.xml
 M aiv-plugin-design/src/main/java/io/github/vaquarkhan/aiv/plugin/design/JavaDesignSurface.java
 M aiv-plugin-invariant-template/src/main/java/io/github/vaquarkhan/aiv/plugin/invariant/CodeMasker.java
 M aiv-plugin-invariant-template/src/main/java/io/github/vaquarkhan/aiv/plugin/invariant/InvariantGate.java
 M aiv-plugin-package-existence/src/main/java/io/github/vaquarkhan/aiv/plugin/pkgexist/DependencyDeclarations.java
 M aiv-plugin-package-existence/src/main/java/io/github/vaquarkhan/aiv/plugin/pkgexist/HttpRegistryClient.java
 M aiv-plugin-package-existence/src/main/java/io/github/vaquarkhan/aiv/plugin/pkgexist/PackageExistenceGate.java
 M aiv-plugin-package-existence/src/test/java/io/github/vaquarkhan/aiv/plugin/pkgexist/PackageExistenceGateTest.java
 M aiv-plugin-security/src/main/java/io/github/vaquarkhan/aiv/plugin/security/SecurityGate.java
 M aiv-plugin-syntax/pom.xml
 M aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/GoSyntaxValidator.java
 M aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/NodeSyntaxValidator.java
 M aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/PythonSyntaxValidator.java
 M aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/SourceValidator.java
 M aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/SyntaxGate.java
 M aiv-plugin-test-adequacy/src/main/java/io/github/vaquarkhan/aiv/plugin/testadequacy/AssertionScanner.java
 M aiv-plugin-test-adequacy/src/main/java/io/github/vaquarkhan/aiv/plugin/testadequacy/TestAdequacyGate.java
 M aiv-plugin-test-adequacy/src/test/java/io/github/vaquarkhan/aiv/plugin/testadequacy/TestAdequacyGateTest.java
 M aiv-report/src/main/java/io/github/vaquarkhan/aiv/report/AuditRecords.java
 M aiv-report/src/main/java/io/github/vaquarkhan/aiv/report/AuditReport.java
 M aiv-report/src/test/java/io/github/vaquarkhan/aiv/report/AuditReportTest.java
 M docs/ARCHITECTURE.md
 M docs/DEVELOPER-CONFIGURATION.md
 M docs/DOCUMENTATION-MAP.md
 M docs/GATES.md
 M docs/GITHUB-QUICKSTART.md
 M docs/README.md
 M docs/SHADOW-PILOT.md
 M docs/TRIAGE-PRODUCT.md
 M docs/_includes/site-nav.html
 M docs/assets/site-nav.js
 M docs/benchmark/dataset.html
 M docs/benchmark/index.html
 M docs/benchmark/limits.html
 M docs/benchmark/results.html
 M docs/compare/index.html
 M docs/guide/index.html
 M docs/index.html
 D docs/slides/AIV-Integrity-Gate-LinkedIn.pdf
 D docs/slides/AIV-Integrity-Gate-LinkedIn.pptx
 M docs/slides/addendum.html
 M docs/slides/index.html
 M docs/tutorials/index.html
 M integrations/jev-bedrock-adapter/jev_bedrock_adapter.py
 M integrations/jev-bedrock-adapter/test_jev_bedrock_adapter.py
 M pom.xml
 M scripts/aiv-pre-commit.ps1
 M scripts/aiv-pre-commit.sh
?? aiv-adapter-git/src/test/java/io/github/vaquarkhan/aiv/adapter/git/GitBlobBatchTest.java
?? aiv-adapter-github/src/main/java/io/github/vaquarkhan/aiv/adapter/github/GithubStepSummary.java
?? aiv-adapter-github/src/test/java/io/github/vaquarkhan/aiv/adapter/github/FindingRankingTest.java
?? aiv-adapter-github/src/test/java/io/github/vaquarkhan/aiv/adapter/github/GithubStepSummaryTest.java
?? aiv-api/src/main/java/io/github/vaquarkhan/aiv/model/ReviewDisposition.java
?? aiv-api/src/main/java/io/github/vaquarkhan/aiv/port/FindingAdjudicator.java
?? aiv-api/src/test/java/io/github/vaquarkhan/aiv/model/ReviewDispositionAdjudicationTest.java
?? aiv-api/src/test/java/io/github/vaquarkhan/aiv/model/ReviewDispositionTest.java
?? aiv-cli/src/test/java/io/github/vaquarkhan/aiv/cli/ReportValueOptionTest.java
?? aiv-cli/src/test/java/io/github/vaquarkhan/aiv/cli/RunOptionsCliTest.java
?? aiv-core/src/main/java/io/github/vaquarkhan/aiv/core/PrFacts.java
?? aiv-core/src/main/java/io/github/vaquarkhan/aiv/core/ReviewShapeAnalyzer.java
?? aiv-core/src/main/java/io/github/vaquarkhan/aiv/core/RunBudget.java
?? aiv-core/src/test/java/io/github/vaquarkhan/aiv/core/AdjudicationTest.java
?? aiv-core/src/test/java/io/github/vaquarkhan/aiv/core/ReviewShapeAnalyzerTest.java
?? aiv-core/src/test/java/io/github/vaquarkhan/aiv/core/RunBudgetAndPrFactsTest.java
?? aiv-plugin-dependency/src/test/java/io/github/vaquarkhan/aiv/plugin/dependency/DependencyManifestsTest.java
?? aiv-plugin-invariant-template/src/test/java/io/github/vaquarkhan/aiv/plugin/invariant/ApplyPatchArtifactTest.java
?? aiv-plugin-invariant-template/src/test/java/io/github/vaquarkhan/aiv/plugin/invariant/VendoredPlaceholderTest.java
?? aiv-plugin-jev/src/main/java/io/github/vaquarkhan/aiv/plugin/jev/JevAdjudicator.java
?? aiv-plugin-jev/src/main/resources/META-INF/services/io.github.vaquarkhan.aiv.port.FindingAdjudicator
?? aiv-plugin-jev/src/test/java/io/github/vaquarkhan/aiv/plugin/jev/JevAdjudicatorTest.java
?? aiv-plugin-package-existence/src/main/java/io/github/vaquarkhan/aiv/plugin/pkgexist/GitRepo.java
?? aiv-plugin-package-existence/src/main/java/io/github/vaquarkhan/aiv/plugin/pkgexist/ImportChecks.java
?? aiv-plugin-package-existence/src/main/resources/io/
?? aiv-plugin-package-existence/src/test/java/io/github/vaquarkhan/aiv/plugin/pkgexist/ImportChecksTest.java
?? aiv-plugin-package-existence/src/test/java/io/github/vaquarkhan/aiv/plugin/pkgexist/PackageJsonMapsTest.java
?? aiv-plugin-security/src/test/java/io/github/vaquarkhan/aiv/plugin/security/PrivateKeyBodyTest.java
?? aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/BatchFiles.java
?? aiv-plugin-syntax/src/main/java/io/github/vaquarkhan/aiv/plugin/syntax/SwcSyntaxValidator.java
?? aiv-plugin-syntax/src/test/java/io/github/vaquarkhan/aiv/plugin/syntax/BatchSyntaxTest.java
?? aiv-plugin-syntax/src/test/java/io/github/vaquarkhan/aiv/plugin/syntax/PreexistingParseFailureTest.java
?? aiv-plugin-syntax/src/test/java/io/github/vaquarkhan/aiv/plugin/syntax/SwcSyntaxValidatorTest.java
?? aiv-plugin-syntax/src/test/java/io/github/vaquarkhan/aiv/plugin/syntax/SyntaxPrecisionTest.java
?? aiv-report/src/test/java/io/github/vaquarkhan/aiv/report/AuditValueTest.java
?? docs/AIDLC/
?? docs/AIRFLOW-TUTORIAL/
?? docs/ARCHITECTURE/
?? docs/CI-SNIPPETS/
?? docs/DEPLOYMENT/
?? docs/DEVELOPER-CONFIGURATION/
?? docs/DEVELOPER-GUIDE/
?? docs/DOCUMENTATION-MAP/
?? docs/EVIDENCE-AND-PROPOSALS/
?? docs/GITHUB-QUICKSTART/
?? docs/HELLO-WORLD/
?? docs/LOCAL-3.0.5-DOCS-SITE-DECK-UPDATE.md
?? docs/MARKETPLACE/
?? docs/MAVEN-VERSION/
?? docs/MCP/
?? docs/MODULE-ADOPTION-GUIDE/
?? docs/PLUGIN-SECURITY/
?? docs/PRE-COMMIT/
?? docs/RELEASE-CANDIDATE/
?? docs/RELEASING/
?? docs/SHADOW-PILOT/
?? docs/TRIAGE-PRODUCT/
?? docs/TRIAGE-REPLAY/
?? docs/TUTORIAL/
?? docs/WHY-NOT-PMD-SEMGREP/
?? docs/benchmark/repositories.html
?? docs/blog/AIV-VERIFIABLE-CHANGE/
?? docs/data/funnel-100-latest.json
?? docs/data/funnel-100-replay-manifest.json
?? docs/data/funnel-100-repositories.json
?? docs/images/aiv-end-to-end-v7.png
?? docs/images/aiv-end-to-end-v7.svg
?? docs/images/aiv-sales-value.png
?? docs/images/aiv-sales-value.src.svg
?? docs/images/aiv-sales-value.svg
?? docs/images/frozen-study-proof.png
?? docs/images/frozen-study-proof.src.svg
?? docs/images/frozen-study-proof.svg
?? docs/images/funnel-100-authority.png
?? docs/images/funnel-100-dashboard.png
?? docs/images/funnel-100-dashboard.svg
?? docs/images/funnel-100-duplicate.png
?? docs/images/funnel-100-human-review.png
?? docs/images/funnel-100-language-repos.png
?? docs/images/funnel-100-language-repos.svg
?? docs/images/funnel-100-result.png
?? docs/images/funnel-100-runtime.png
?? docs/images/funnel-100-waiting.png
?? docs/images/funnel-100-waiting.src.svg
?? docs/images/funnel-100-waiting.svg
?? docs/images/github-pr-surfaces.png
?? docs/images/github-pr-surfaces.src.svg
?? docs/images/github-pr-surfaces.svg
?? docs/images/notification-flow.png
?? docs/images/notification-flow.src.svg
?? docs/images/notification-flow.svg
?? docs/slides/AIV-Integrity-Gate-Professional-70-slides-v7-final.pdf
?? docs/slides/AIV-Integrity-Gate-Professional-70-slides-v7-final.pptx
?? docs/slides/AIV-Integrity-Gate-Professional-90-slides-v8-final.pdf
?? docs/slides/AIV-Integrity-Gate-Professional-90-slides-v8-final.pptx
?? docs/slides/AIV-Integrity-Gate-Professional-93-slides-v9-final.pdf
?? docs/slides/AIV-Integrity-Gate-Professional-93-slides-v9-final.pptx
?? docs/tutorials/configure-project.html
?? docs/tutorials/github-ci.html
?? docs/tutorials/hello-world.html
?? docs/tutorials/local-run.html
?? docs/tutorials/read-results.html
?? scripts/build-funnel-repository-history.py
?? scripts/validate-funnel-public-data.py
```
