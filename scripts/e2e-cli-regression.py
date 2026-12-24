#!/usr/bin/env python3
"""End-to-end CLI regression suite against small temporary Git fixture repos.

Exercises the shaded aiv-cli JAR on four historical false-positive regression
cases, one hard-block control fixture, and one assertion-free test at
severity fail and at severity warn. It checks exit codes and per-gate verdicts:
a gate blocks only when it failed and blocks_ci is true. Runs offline with no model calls or registry lookups.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
POM_VERSION = re.search(
    r"<artifactId>aiv-gate</artifactId>\s*<version>([^<]+)</version>",
    (ROOT / "pom.xml").read_text(encoding="utf-8"),
).group(1)

BASE_CONFIG = """\
gates:
  - id: syntax
    enabled: true
  - id: invariant
    enabled: true
  - id: test-adequacy
    enabled: true
    severity: fail
    config:
      check_assertions: true
"""

ASSERTION_FREE_TEST = {
    "src/test/java/com/example/NoAssertTest.java": (
        "package com.example;\n"
        "import org.junit.jupiter.api.Test;\n"
        "class NoAssertTest {\n"
        "    @Test\n"
        "    void runsWithoutChecking() {\n"
        "        new StringBuilder(\"x\").reverse();\n"
        "    }\n"
        "}\n"
    ),
}

FIXTURES = [
    {
        "name": "yaml-application-tags",
        "files": {
            "config/app.yaml": "service: !Ref MyService\nitems:\n  - !Sub ${Env}-worker\n",
        },
        "expected_exit": 0,
        "must_block": [],
        "must_not_block": ["syntax", "invariant"],
    },
    {
        "name": "snapshot-type-name",
        "files": {
            "src/test/java/com/example/SnapshotTest.java": (
                "package com.example;\n"
                "import org.junit.jupiter.api.Test;\n"
                "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                "class SnapshotTest {\n"
                "    record Snapshot(int id) {}\n"
                "    @Test\n"
                "    void readsSnapshot() {\n"
                "        Snapshot s = new Snapshot(1);\n"
                "        assertEquals(1, s.id());\n"
                "    }\n"
                "}\n"
            ),
        },
        "expected_exit": 0,
        "must_block": [],
        "must_not_block": ["test-adequacy", "syntax"],
    },
    {
        "name": "multiline-parameterized-annotation",
        "files": {
            "src/test/java/com/example/ParamTest.java": (
                "package com.example;\n"
                "import org.junit.jupiter.params.ParameterizedTest;\n"
                "import org.junit.jupiter.params.provider.ValueSource;\n"
                "import static org.junit.jupiter.api.Assertions.assertTrue;\n"
                "class ParamTest {\n"
                "    @ParameterizedTest(\n"
                "        name = \"case {0}\"\n"
                "    )\n"
                "    @ValueSource(strings = {\"a\", \"b\"})\n"
                "    void acceptsValue(String value) {\n"
                "        assertTrue(!value.isEmpty());\n"
                "    }\n"
                "}\n"
            ),
        },
        "expected_exit": 0,
        "must_block": [],
        "must_not_block": ["test-adequacy", "syntax"],
    },
    {
        "name": "validate-helper-asserts",
        "files": {
            "src/test/java/com/example/ValidateHelperTest.java": (
                "package com.example;\n"
                "import org.junit.jupiter.api.Test;\n"
                "import static org.junit.jupiter.api.Assertions.assertNotNull;\n"
                "class ValidateHelperTest {\n"
                "    @Test\n"
                "    void checksPayload() {\n"
                "        validatePayload(\"ok\");\n"
                "    }\n"
                "    private void validatePayload(String payload) {\n"
                "        assertNotNull(payload);\n"
                "    }\n"
                "}\n"
            ),
        },
        "expected_exit": 0,
        "must_block": [],
        "must_not_block": ["test-adequacy", "syntax"],
    },
    {
        "name": "conflict-marker-blocks",
        "files": {
            "src/main/java/com/example/Broken.java": (
                "package com.example;\n"
                "class Broken {\n"
                "<<<<<<< HEAD\n"
                "    int x = 1;\n"
                "=======\n"
                "    int x = 2;\n"
                ">>>>>>> branch\n"
                "}\n"
            ),
        },
        "expected_exit": 1,
        "must_block": ["invariant"],
        "must_not_block": [],
    },
    {
        "name": "assertion-free-test-blocks-at-severity-fail",
        "files": ASSERTION_FREE_TEST,
        "expected_exit": 1,
        "must_block": ["test-adequacy"],
        "must_not_block": ["syntax", "invariant"],
    },
    {
        "name": "assertion-free-test-advises-at-severity-warn",
        "config": BASE_CONFIG.replace("    severity: fail\n", "    severity: warn\n"),
        "files": ASSERTION_FREE_TEST,
        "expected_exit": 0,
        "must_block": [],
        "must_not_block": ["test-adequacy"],
        "must_advise": ["test-adequacy"],
    },
]


def resolve_jar() -> Path:
    env_jar = os.environ.get("AIV_CLI_JAR")
    if env_jar:
        return Path(env_jar)
    return ROOT / "aiv-cli" / "target" / f"aiv-cli-{POM_VERSION}.jar"


def git(cwd: Path, *args: str) -> None:
    subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True, text=True)


def blocking_gates(report: dict) -> set[str]:
    """Gates that failed and block CI. An advisory gate can fail (passed: false) without blocking."""
    return {
        g.get("gate_id") or g.get("id")
        for g in report.get("gates", [])
        if not g.get("passed", True) and g.get("blocks_ci", False)
    }


def advisory_gates(report: dict) -> set[str]:
    """Gates that failed without blocking CI (severity: warn)."""
    return {
        g.get("gate_id") or g.get("id")
        for g in report.get("gates", [])
        if not g.get("passed", True) and not g.get("blocks_ci", False)
    }


def run_fixture(jar: Path, fixture: dict) -> list[str]:
    errors: list[str] = []
    name = fixture["name"]
    with tempfile.TemporaryDirectory(prefix=f"aiv-e2e-{name}-") as tmp:
        repo = Path(tmp)
        git(repo, "init", "-b", "main")
        git(repo, "config", "user.email", "e2e@example.com")
        git(repo, "config", "user.name", "AIV E2E")
        cfg = repo / ".aiv" / "config.yaml"
        cfg.parent.mkdir(parents=True, exist_ok=True)
        cfg.write_text(fixture.get("config", BASE_CONFIG), encoding="utf-8")
        (repo / "README.md").write_text("# Fixture\n", encoding="utf-8")
        git(repo, "add", ".")
        git(repo, "commit", "-m", "base")

        git(repo, "checkout", "-b", "feature")
        for rel, content in fixture["files"].items():
            target = repo / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        git(repo, "add", ".")
        git(repo, "commit", "-m", f"fixture: {name}")

        out_json = repo / "report.json"
        proc = subprocess.run(
            [
                "java", "-jar", str(jar),
                "--workspace", str(repo),
                "--diff", "main",
                "--head", "HEAD",
                "--output-json", str(out_json),
            ],
            cwd=repo,
            capture_output=True,
            text=True,
            timeout=120,
        )
        if proc.returncode != fixture["expected_exit"]:
            errors.append(
                f"{name}: expected exit {fixture['expected_exit']}, got {proc.returncode}\n"
                f"  stdout: {proc.stdout[-400:]}\n  stderr: {proc.stderr[-400:]}"
            )
        if not out_json.is_file():
            errors.append(f"{name}: missing JSON report {out_json}")
            return errors

        report = json.loads(out_json.read_text(encoding="utf-8"))
        blocking = blocking_gates(report)
        advisory = advisory_gates(report)
        for gate_id in fixture.get("must_advise", []):
            if gate_id not in advisory:
                errors.append(f"{name}: expected gate '{gate_id}' to fail as advisory, advisory={sorted(advisory)}")
        for gate_id in fixture["must_block"]:
            if gate_id not in blocking:
                errors.append(f"{name}: expected gate '{gate_id}' to block, blocking={sorted(blocking)}")
        for gate_id in fixture["must_not_block"]:
            if gate_id in blocking:
                errors.append(f"{name}: expected gate '{gate_id}' not to block, blocking={sorted(blocking)}")
    return errors


def main() -> int:
    jar = resolve_jar()
    if not jar.is_file():
        print(f"ERROR: CLI JAR not found at {jar}. Build with 'mvn -B -ntp package -DskipTests' or set AIV_CLI_JAR.")
        return 2
    all_errors: list[str] = []
    for fixture in FIXTURES:
        errs = run_fixture(jar, fixture)
        if errs:
            all_errors.extend(errs)
            print(f"FAIL  {fixture['name']}")
        else:
            print(f"PASS  {fixture['name']}")
    if all_errors:
        print("\nE2E CLI regression failures:")
        for e in all_errors:
            print(" -", e)
        return 1
    print(f"\nAll {len(FIXTURES)} E2E CLI regression fixtures passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
