# Demos: ready-to-use configs for Airflow and Iceberg

Two complete AIV policies you can copy straight into your repository, each with a
one-command sample run so you can see what AIV flags before you commit to it.
Everything runs offline in about a minute.

The full demo folder (configs, sample PRs, run scripts, and detailed walkthroughs)
lives in the repository under [`demos/`](https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/demos):

- **Airflow (Python)** ,  [`demos/airflow/`](https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/demos/airflow)
- **Iceberg (Java, ASF)** ,  [`demos/iceberg/`](https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/demos/iceberg)

## The problem

Maintainers are drowning in pull requests, a growing share AI-assisted and
low-value: placeholder names, old code left commented out, edit-tool artifacts
pasted into source, hardcoded paths, one-word titles, no tests. Reviewer time is
the scarce resource, and the only way to find these today is to read every PR by
hand.

## What AIV does

AIV reads the diff, runs **deterministic** gates (same result every time, exact
file and line), then **flags**, **labels** (neutral `aiv:findings`, never about
authorship), and **categorizes** the PR. A **human decides** what is worth their
time. AIV never guesses who wrote the code and never auto-closes anything.

Every gate starts **advisory**. Nothing blocks a merge until you promote a rule
to `fail` after it has shown zero false positives on your own merged-PR history.

## Use a config

Copy one config to `<your-repo>/.aiv/config.yaml` and commit it to your default
branch:

- Airflow: [`demos/airflow/.aiv/config.yaml`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/demos/airflow/.aiv/config.yaml) ,  Python-oriented; Java-only gates off; the `airflow` rule pack and ruff (via `external`) on.
- Iceberg: [`demos/iceberg/.aiv/config.yaml`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/demos/iceberg/.aiv/config.yaml) ,  Java-aware gates on, plus the Apache `license-header` check.

Then add the GitHub Action from the [five-minute setup](GITHUB-QUICKSTART.md).

## See it run

Download the published `3.0.0` jar from Maven Central, then run a demo:

```bash
curl -fsSL -o aiv-cli.jar "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.0/aiv-cli-3.0.0.jar"
java -jar aiv-cli.jar --version
```

Expected: `aiv-cli 3.0.0`.

```bash
AIV_JAR="$PWD/aiv-cli.jar" bash demos/airflow/run-demo.sh
```

On Windows PowerShell:

```powershell
curl.exe -fsSL -o aiv-cli.jar "https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.0/aiv-cli-3.0.0.jar"
java -jar aiv-cli.jar --version
.\demos\airflow\run-demo.ps1 -Jar (Resolve-Path aiv-cli.jar)
```

To build the same jar from this source tree instead:

```bash
mvn -pl aiv-cli -am package -DskipTests        # -> aiv-cli/target/aiv-cli-3.0.0.jar
cd demos/airflow && ./run-demo.sh               # or .\run-demo.ps1 on Windows
```

### Airflow sample output

```
Overall: PASS
  invariant:       ADVISORY - AI edit-artifact / elision marker found in dags/demo_pipeline.py
  deadcode:        ADVISORY - Commented-out code block (3 lines)
  build-smell:     ADVISORY - Unpinned container base image on added line in Dockerfile
  rules:           ADVISORY - dag_id 'demo_pipeline' matches the placeholder pattern
  review-effort:   ADVISORY - fast-track (27 added lines across 2 files)
  change-category: ADVISORY - source-change
  pr-metadata:     ADVISORY - Title is too short
  test-adequacy:   ADVISORY - Production file changed with no test
```

### Iceberg sample output

```
Overall: PASS
  license-header:  ADVISORY - Missing license header in new file .../SnapshotCleaner.java
  invariant:       ADVISORY - AI edit-artifact / elision marker found
  deadcode:        ADVISORY - Commented-out code block (5 lines)
  change-category: ADVISORY - fix
  review-effort:   ADVISORY - fast-track (20 added lines across 1 files)
  pr-metadata:     ADVISORY - Title is too short
  test-adequacy:   ADVISORY - Production file changed with no test
```

`Overall: PASS` because everything is advisory. Each line is a reviewer cue, and
full structured evidence is written to `demo-report.json`.

## How it helps

Reviewers open a labeled, categorized queue instead of reading every PR cold.
Obvious "clean this up first" PRs are handled before anyone spends review time;
clean PRs flow straight through. No false accusations, no auto-closing, and trust
is earned per-repo through calibration.

For the full story, read the walkthroughs in
[`demos/airflow/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/demos/airflow/README.md)
and [`demos/iceberg/README.md`](https://github.com/vaquarkhan/aiv-integrity-gate/blob/main/demos/iceberg/README.md),
then the hands-on [Hello World](HELLO-WORLD.md) lab and the [Gates reference](gates/reference.html).
