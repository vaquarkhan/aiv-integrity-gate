#!/usr/bin/env python3
"""Replay test-adequacy.missing-tests for every scored PR that reported it.

The harness rebuilds only the files a PR touches, so the gate cannot see an existing conventional test
elsewhere in the repository. This replay applies the same file rules as TestPaths.java twice:

- partial: the harness workspace (only test files changed by the PR count), with comment-only files skipped
- full: the repository tree at the PR base commit, as a CI checkout would see it

Needs the local bare clone (repo.git) and stored PR files (prs/). Writes results/missing_tests_replay.json:
{"<pr>": {"partial": [files still flagged], "full": [files still flagged]}}.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
from pathlib import Path

HERE = Path(os.environ.get("AIV_BENCH_DIR") or Path(__file__).resolve().parent).resolve()
REPO = HERE / "repo.git"
OUT = HERE / "results" / "missing_tests_replay.json"
CODE_EXT = (".java", ".kt", ".py", ".js", ".ts", ".jsx", ".tsx", ".mjs", ".go", ".rs", ".rb", ".scala")
TEST_DIR = re.compile(r"(^|/)(test|tests|__tests__|spec|specs|testing|src/test|src/integrationtest)(/|$)")
TEST_BASE = re.compile(
    r"(?i)(^test_.*\.py$)|(_test\.(py|go|rb)$)|(^test.*\.py$)|((Test|Tests|IT|TestCase|Spec)\.(java|kt|scala)$)"
    r"|(\.(test|spec)\.(js|ts|jsx|tsx|mjs)$)|(_spec\.rb$)")
NOT_PROD = {"__init__.py", "setup.py", "conf.py", "conftest.py", "module-info.java", "package-info.java",
            "index.ts", "index.js", "main.py", "__main__.py"}
NOT_PROD_DIRS = ("/generated/", "/examples/", "/docs/", "/scripts/", "/benchmarks/", "/demos/")


def base(p: str) -> str:
    return p.rsplit("/", 1)[-1]


def stem(b: str) -> str:
    return b[:b.rfind(".")] if b.rfind(".") > 0 else b


def is_code(p: str) -> bool:
    return p.lower().endswith(CODE_EXT) and not p.lower().endswith(".d.ts")


def is_test(p: str) -> bool:
    return bool(TEST_DIR.search(p.lower()) or TEST_BASE.search(base(p)))


def is_prod(p: str) -> bool:
    if not is_code(p) or is_test(p) or base(p).lower() in NOT_PROD:
        return False
    return not any(x in "/" + p.lower() for x in NOT_PROD_DIRS)


def candidates(p: str) -> set[str]:
    s = stem(base(p)).lower()
    return {s + "test", s + "tests", "test" + s, s + "it", s + "spec", s + "testcase",
            "test_" + s, s + "_test", s + "_spec", s + ".test", s + ".spec"}


def comment_only(patch: str) -> bool:
    for line in (patch or "").splitlines():
        if line.startswith(("+++", "---", "@@")) or line[:1] not in ("+", "-"):
            continue
        t = line[1:].strip()
        if t and not t.startswith(("//", "/*", "*", "#")):
            return False
    return True


_trees: dict[str, set[str] | None] = {}


def tree_test_stems(sha: str) -> set[str] | None:
    if sha not in _trees:
        out = subprocess.run(["git", "--git-dir", str(REPO), "ls-tree", "-r", "--name-only", sha],
                             capture_output=True, text=True).stdout.splitlines()
        _trees[sha] = {stem(base(p)).lower() for p in out if is_code(p) and is_test(p)} if out else None
    return _trees[sha]


def flagged_files(files: list[dict], workspace_stems: set[str]) -> list[str]:
    changed_tests = {stem(base(f["filename"])).lower() for f in files if is_code(f["filename"]) and is_test(f["filename"])}
    out = []
    for f in files:
        p = f["filename"]
        if f.get("status") == "removed" or not is_prod(p):
            continue
        if f.get("patch") and comment_only(f["patch"]):
            continue
        c = candidates(p)
        if c & changed_tests or c & workspace_stems:
            continue
        out.append(p)
    return out


def main() -> int:
    rows = [json.loads(l) for l in (HERE / "results" / "rows.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
    result: dict[str, dict] = {}
    for r in rows:
        rules = (r.get("advisory_rules") or []) + (r.get("blocking_rules") or [])
        if r["status"] not in ("passed", "blocked") or "test-adequacy.missing-tests" not in rules:
            continue
        pr = json.loads((HERE / "prs" / f"{r['number']}.json").read_text(encoding="utf-8"))
        files = [f for f in pr.get("files") or [] if f.get("filename")]
        tree = tree_test_stems(pr.get("base_sha") or "")
        result[str(r["number"])] = {
            "partial": flagged_files(files, set()),
            "full": flagged_files(files, tree) if tree is not None else None,
        }
    lines = [f"{json.dumps(k)}: {json.dumps(v, separators=(',', ':'), sort_keys=True)}" for k, v in sorted(result.items())]
    OUT.write_text("{\n" + ",\n".join(lines) + "\n}\n", encoding="utf-8", newline="\n")
    print(f"wrote {OUT} ({len(result)} PRs)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
