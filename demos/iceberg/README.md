# AIV demo: Apache Iceberg (complete beginner walkthrough)

This page takes you from "I have nothing installed" to "AIV flagged a bad pull
request for me", one copy-paste command at a time. No prior AIV knowledge needed.
Everything runs on your own machine, offline, in a few minutes.

**Proof on real data:** AIV scored one year of Apache Iceberg pull requests (3,767 PRs, all 23 gates).
Open the [clickable report](https://vaquarkhan.github.io/aiv-integrity-gate/iceberg-proof/) or the
committed copy in [`proof-1yr/`](proof-1yr/README.md).

**What you will do:** install three tools, get the AIV program (one `.jar` file),
run it on a sample bad pull request, understand the result, then copy the config
into your own Iceberg repo and turn it on in GitHub.

---

## 0. The 60-second version (for the impatient)

```bash
# 1. get AIV (download the released program) and check it is the published file
curl -fsSL -o aiv-cli.jar "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.6/aiv-cli-3.0.6.jar"
curl -fsSL -o aiv-cli.jar.sha256 "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.6/aiv-cli-3.0.6.jar.sha256"
echo "$(cut -d' ' -f1 aiv-cli.jar.sha256)  aiv-cli.jar" | sha256sum -c -   # macOS: shasum -a 256 -c

# 2. run the demo (from inside this demos/iceberg folder)
AIV_PR_TITLE="fix stuff" java -jar /full/path/to/aiv-cli.jar --workspace . --diff-json sample-change.diff.json
```

Everyone else: read on. Each step says exactly what to type and what you should
see.

---

## 1. What is AIV, in one paragraph

AIV reads the *difference* a pull request introduces (the added/changed lines)
and runs a list of mechanical checks called **gates**. Each gate looks for one
objective problem: a new Java file with no Apache license header, a leftover
edit-tool artifact, a commented-out block of old code, a missing test, and so on.
AIV then prints a report and (in GitHub) adds a label. It does **not** guess
whether a human or an AI wrote the code, and it never closes a pull request. It
points; a human decides.

---

## 2. Install the three tools you need

You need **JDK 17 or newer**, **Maven** (only if you build from source), and **Git**.
Check what you already have:

```bash
java -version      # want: version "21...."
mvn -version       # want: Apache Maven 3.9 or newer
git --version      # any recent version
```

If a command says "not found", install it:

| Tool | Windows | macOS | Linux (Debian/Ubuntu) |
|------|---------|-------|------------------------|
| Java 21 | Download **Amazon Corretto 21** from aws.amazon.com/corretto and run the installer | `brew install --cask corretto21` | `sudo apt install openjdk-21-jdk` |
| Maven | Download from maven.apache.org, unzip, add its `bin` to PATH | `brew install maven` | `sudo apt install maven` |
| Git | git-scm.com/download/win | `brew install git` | `sudo apt install git` |

Re-run the three `-version` checks until all three work. **Maven is only needed
if you build AIV from source (Step 3, Option B).** If you download the released
jar (Option A), you can skip Maven. (Iceberg itself is a huge Gradle/Java project,
but you do **not** need to build Iceberg to use AIV ,  AIV only reads the diff.)

---

## 3. Get the AIV program (one `.jar` file)

AIV is a single Java program. You either **download** it or **build** it.

### Option A ,  download the released jar (easiest)

```bash
curl -fsSL -o aiv-cli.jar "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.6/aiv-cli-3.0.6.jar"
curl -fsSL -o aiv-cli.jar.sha256 "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.6/aiv-cli-3.0.6.jar.sha256"
echo "$(cut -d' ' -f1 aiv-cli.jar.sha256)  aiv-cli.jar" | sha256sum -c -   # macOS: shasum -a 256 -c
java -jar aiv-cli.jar --version
```
The `sha256sum` line must print `aiv-cli.jar: OK`. The value is the `.sha256` file published next to the JAR on Maven Central; if it fails, delete the file and download again.
Expected: it prints `aiv-cli 3.0.6`. Remember where `aiv-cli.jar` is; you will
point at it below.

### Option B ,  build from source (gets the newest gates)

```bash
git clone https://github.com/vaquarkhan/aiv-integrity-gate.git
cd aiv-integrity-gate
mvn -pl aiv-cli -am package -DskipTests
```
This writes the program to `aiv-cli/target/aiv-cli-<version>.jar`, where `<version>` is the `<version>` in the root `pom.xml`.

> Tip: set an environment variable so you do not retype the path.
> macOS/Linux: `export AIV_JAR="$PWD/aiv-cli/target/aiv-cli-<version>.jar"`
> Windows PowerShell: `$env:AIV_JAR = "$PWD\aiv-cli\target\aiv-cli-<version>.jar"`

---

## 4. Run the demo (watch AIV catch a bad PR)

This demo folder is a tiny fake repository. It already contains:

```
demos/iceberg/
  .aiv/config.yaml          <- the policy (which gates are on)
  sample-change.diff.json   <- a pretend "bad" pull request (one new Java class)
  run-demo.ps1 / run-demo.sh <- a one-command runner
```

Open a terminal and move **into this folder**:

```bash
cd demos/iceberg
```

Run it with the included script:

```powershell
# Windows PowerShell
.\run-demo.ps1
```
```bash
# macOS / Linux
./run-demo.sh
```

If the script cannot find the jar, pass it: `.\run-demo.ps1 -Jar C:\path\to\aiv-cli.jar`
or `AIV_JAR=/path/to/aiv-cli.jar ./run-demo.sh`.

**What the script runs for you** (you can type this yourself instead):

```bash
# from inside demos/iceberg
AIV_PR_TITLE="fix stuff" \
java -jar "$AIV_JAR" \
  --workspace . \
  --diff-json sample-change.diff.json \
  --output-json demo-report.json
```

What each part means:
- `--workspace .` ,  the folder to analyse. **AIV reads the policy from
  `<workspace>/.aiv/config.yaml`**, i.e. `demos/iceberg/.aiv/config.yaml`.
- `--diff-json sample-change.diff.json` ,  the pretend pull request (no real git
  repo needed to try it).
- `--output-json demo-report.json` ,  write the full machine-readable result.
- `AIV_PR_TITLE="fix stuff"` ,  pretend the PR title is "fix stuff" (GitHub
  supplies this automatically in real life).

---

## 5. What you should see

```
Overall: PASS
  invariant: ADVISORY - AI edit-artifact / elision marker found in core/src/main/java/org/apache/iceberg/demo/SnapshotCleaner.java
  syntax: PASS - OK
  security: PASS - OK
  pr-metadata: ADVISORY - Title is too short to describe the change (needs at least 3 words)
  license-header: ADVISORY - Missing license header in new file core/src/main/java/org/apache/iceberg/demo/SnapshotCleaner.java ...
  test-adequacy: ADVISORY - Production file changed with no test in this change and no conventional test found ...
  duplication: PASS - OK
  package-existence: PASS - OK
  review-routing: PASS - tier=lite; default tier; lines=0; files=1
  deadcode: ADVISORY - Commented-out code block (5 lines) added at core/src/main/java/org/apache/iceberg/demo/SnapshotCleaner.java:9
  build-smell: PASS - OK
  tangled-change: PASS - OK
  review-effort: ADVISORY - fast-track (20 changed lines across 1 files)
  change-category: ADVISORY - fix
```

`review-routing` reports `lines=0` here because the in-memory demo diff has no git line totals.

`Overall: PASS` is expected here: every gate in the demo is **advisory**, so it
reports but does not fail the build. Each `ADVISORY` line is a reviewer hint:

| Line | What it caught |
|------|----------------|
| `license-header` | a new `.java` file with no Apache license header (ASF requires one) |
| `invariant` | `// ... rest of method unchanged ...` left in the source (an edit-tool artifact) |
| `deadcode` | an old method left commented out |
| `pr-metadata` | the title "fix stuff" is too thin to review from |
| `test-adequacy` | a new class with no test |
| `change-category` | AIV read the title and bucketed the PR as a **fix** |
| `review-effort` | routing hint: small, safe to review quickly |

The complete result is in `demo-report.json`.

---

## 6. The config file explained (`.aiv/config.yaml`)

This is the one file you care about. Open `demos/iceberg/.aiv/config.yaml`.
It lists **all 23 gates**; each is either `enabled: true` (advisory) or
`enabled: false`. The shape is always:

```yaml
schema_version: 1
fail_fast: false          # run every gate, don't stop at the first problem
gates:
  - id: license-header    # the gate's name
    enabled: true         # turn it on
    severity: warn        # "warn" = advisory (report only). "fail" = block the PR.
    config:
      header_markers:     # what a valid header must contain
        - "Licensed to the Apache Software Foundation"
        - "SPDX-License-Identifier: Apache-2.0"
```

Rules of thumb for this Iceberg config:
- **Everything starts `severity: warn`** so AIV never blocks a merge on day one.
- **Java-aware gates are on** (`syntax`, `invariant`, `package-existence`,
  `test-adequacy`, `security`, `duplication`) plus the Apache **`license-header`**.
- It does **not** replace tools Iceberg already runs (Spotless, Checkstyle,
  ErrorProne, gitleaks, Apache RAT). Fold those in later via the `external` gate.
- `dependency` is off in the demo because it needs a checked-out `build.gradle` /
  `pom.xml` to know the declared dependencies; turn it on in a real repo.

You do not have to understand every gate. Start with this file as-is.

---

## 7. Use it on YOUR OWN Iceberg repo

Three steps.

**Step 7a ,  add the config.** Copy the demo policy into your repo at the path
`.aiv/config.yaml` (a folder named `.aiv` at the top of your repo, containing
`config.yaml`):

```bash
# from the top of your repo
mkdir -p .aiv
cp /path/to/demos/iceberg/.aiv/config.yaml .aiv/config.yaml
git add .aiv/config.yaml
git commit -m "Add AIV policy"
git push            # (your repo; your normal workflow)
```
Committing it to your **default branch** matters: AIV reads the policy from the
protected base branch, so a pull request cannot secretly weaken the rules that
judge it.

**Step 7b ,  run it locally against a real change.** Instead of `--diff-json`, you
point AIV at two git references (the base branch and your branch):

```bash
java -jar "$AIV_JAR" --workspace . --diff main --head HEAD
```
`--diff main` = the branch you will merge into; `--head HEAD` = your current
commit. AIV computes the difference itself using git.

**Step 7c ,  fix what matters, ignore what doesn't.** Advisory findings are hints.
When you trust a gate enough (real problems, no false alarms on your merged PRs
for ~90 days), change that gate's `severity: warn` to `severity: fail` in
`.aiv/config.yaml`. Now it blocks. You earn blocking; you don't start there.
`license-header` is often the first gate an ASF project promotes to `fail`.

---

## 8. Turn it on in GitHub (so it runs on every pull request)

This is the "how it works with git" part. You add **one workflow file** so GitHub
runs AIV automatically whenever someone opens a pull request.

Create `.github/workflows/aiv.yml` in your repo:

```yaml
name: AIV Gate            # the Copilot workflow (step 9) waits for this exact name
on:
  pull_request:            # run on every PR
permissions:
  contents: read
  checks: write
  pull-requests: write     # needed when AIV adds a label or comment (step 9a)
jobs:
  aiv:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
        with:
          fetch-depth: 0    # AIV needs full history to compute the diff
      - uses: actions/setup-java@v6
        with: { distribution: temurin, java-version: "21" }
      - name: Download AIV
        run: |
          curl -fsSL -o aiv-cli.jar "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.6/aiv-cli-3.0.6.jar"
          curl -fsSL -o aiv-cli.jar.sha256 "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.6/aiv-cli-3.0.6.jar.sha256"
          echo "$(cut -d' ' -f1 aiv-cli.jar.sha256)  aiv-cli.jar" | sha256sum -c -
      - name: Run AIV
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}   # read by the label and comment options; GH_TOKEN is not read
        run: java -jar aiv-cli.jar --workspace . --diff "origin/${{ github.base_ref }}" --head HEAD --output-json aiv-report.json
```

Commit and push this file. From now on:
1. Someone opens a pull request.
2. GitHub runs this workflow.
3. AIV reads the PR's diff, runs the gates from your committed `.aiv/config.yaml`,
   and reports. With advisory gates it never blocks; when you promote a gate to
   `fail`, a failing gate turns the check red.

> The repository ships a hardened, pinned Action and extra label/comment options.
> When ready, follow `docs/GITHUB-QUICKSTART.md` and `docs/DEPLOYMENT.md`. The
> workflow above is the simplest thing that works.

---

## 9. (Optional) Add a GitHub Copilot review after AIV

AIV catches the *objective, mechanical* problems. A model reviewer like GitHub
Copilot is good at the *judgement* ones (intent, architecture, odd interactions).
This repo ships a ready, unit-tested pipeline that runs them in the right order so
you never waste model budget on a PR that still has obvious defects:

1. **Stage 1 - AIV** (deterministic). Runs first.
2. **Stage 2 - Copilot review** (advisory). Runs *only after AIV passes* on that
   commit. It never blocks the PR.
3. **Stage 3 - a human** merges.

### 9a. Let AIV label a "review tier" (the config part)

Your `demos/iceberg/.aiv/config.yaml` already turns the `review-routing` gate on.
It never blocks; it just computes a tier (`none` / `lite` / `balanced`) from the
paths and size of the change, so the Copilot stage can decide whether to review
and at what effort:

```yaml
  - id: review-routing
    enabled: true
    severity: warn
    config:
      default_tier: lite
      tiers:
        - tier: none                 # skip AI review: CI/build + security changes
          paths: [".github/workflows/**", "SECURITY.md", "**/security/**", "**/*.gradle", "gradle/**"]
        - tier: balanced             # fuller review for large or core engine changes
          paths: ["core/**", "api/**", "spark/**", "flink/**"]
          min_lines_changed: 200
        - tier: balanced
          min_files_changed: 15
```

To publish the tier as a PR label, add `--label-review-tier` to the AIV run in
your GitHub Action (the one from step 8). The step needs `GITHUB_TOKEN` and the
workflow needs `pull-requests: write`; without the token the CLI exits 2:

```yaml
      - name: Run AIV
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
        run: java -jar aiv-cli.jar --workspace . --diff "origin/${{ github.base_ref }}" --head HEAD --label-review-tier --output-json aiv-report.json
```

AIV then puts an `aiv:review-none` / `aiv:review-lite` / `aiv:review-balanced`
label on the PR.

### 9b. Add the Copilot workflow

Copy the ready workflow `.github/workflows/copilot-review.yml` from this repo into
your repo (it is already written and unit-tested; do not hand-edit it). It waits
for your AIV workflow named **"AIV Gate"** to finish, and requests a Copilot
review only when AIV passed on that exact commit.

> Make sure your AIV workflow is named `AIV Gate` (the `name:` field in
> `.github/workflows/aiv.yml`) so the Copilot workflow can wait for it.

### 9c. Give it a token and pick a mode (GitHub settings)

In your repository's **Settings -> Secrets and variables -> Actions**:

- **Secret `COPILOT_REVIEW_TOKEN`** - a fine-grained token (permission *Pull
  requests: write*) for a user/machine account that has Copilot code review.
  Without it the workflow still runs and just warns.
- **Variable `AIV_COPILOT_MODE`**:
  - `label` (default, safest) - a maintainer adds the `ai-review-requested` label
    to a PR to request the review. Opt-in, one re-review per new passing commit.
  - `auto` - every PR that passes AIV gets a Copilot review automatically.
- Add the `no-ai-review` label to any PR you want to skip.
- PRs labelled `aiv:review-none` (from 9a) get no AI review. Optional secrets
  `COPILOT_REVIEW_TOKEN_LITE` / `COPILOT_REVIEW_TOKEN_BALANCED` pick the effort
  per tier.

That is the whole integration: AIV decides *whether a PR is even worth a model's
time*, then Copilot spends its effort only on the ones that cleared the objective
bar. Full security model and details: `docs/pipeline-aiv-copilot.md` and the
comment header of `.github/workflows/copilot-review.yml`.

---

## 10. How this helps (the point)

Without AIV, a maintainer reads every pull request from scratch to find the
low-value ones. With AIV, the queue arrives pre-sorted: this demo PR has a missing
license header, an edit artifact, dead code, and no test ,  an obvious "please
clean up and add a test first", spotted before a human spent any time. A clean PR
produces no findings and goes straight to review (and, with step 9, to an AI
reviewer). No one is accused of using AI, and nothing is auto-closed.

---

## 11. Troubleshooting

| Problem | Fix |
|---------|-----|
| `java: command not found` | Install Java 21 (Step 2) and reopen the terminal. |
| `Error: Unable to access jarfile` | Use the full path to the jar, or set `AIV_JAR`. |
| `mvn: command not found` | Only needed for build-from-source; use Option A (download) instead. |
| Script can't find the jar | `.\run-demo.ps1 -Jar C:\path\to\aiv-cli.jar` or `AIV_JAR=... ./run-demo.sh`. |
| In CI: "base policy unavailable" | Add `fetch-depth: 0` to the checkout step and commit `.aiv/config.yaml` to the base branch first. |

More: the cross-project tour is `demos/README.md`; every gate explained
one-by-one is `docs/HELLO-WORLD.md`; a narrower ASF starting point is
`aiv init --preset asf`.
