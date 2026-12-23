#!/usr/bin/env python3
"""Score stored 1-year apache/iceberg PRs with aiv-cli 3.0.1 and all 23 gates.

Uses the local bare clone benchmarks/iceberg-1yr/repo.git to read base file
contents without making GitHub API calls. Applies the stored GitHub PR patch
onto those base files in an isolated temp git repo, pins the 23-gate policy
at base, and runs the aiv-cli jar built from this checkout (or AIV_BENCH_JAR) with AIV_PR_TITLE and AIV_PR_BODY.

Outputs:
  benchmarks/iceberg-1yr/results/rows.jsonl
  benchmarks/iceberg-1yr/results/summary.json
  benchmarks/iceberg-1yr/results/report.md
"""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
import time
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(os.environ.get("AIV_BENCH_DIR") or Path(__file__).resolve().parent).resolve()
BENCH_REPO = os.environ.get("AIV_BENCH_REPO", "apache/iceberg")
REPO_GIT = HERE / "repo.git"
PRS_DIR = HERE / "prs"
POLICY_DIR = ROOT / "benchmarks" / "industry-e2e" / "policy-23"
OUT = HERE / "results"
ROWS = OUT / "rows.jsonl"
RESCORED_ROWS = OUT / "rows-rescored.jsonl"
SUMMARY = OUT / "summary.json"
REPORT = OUT / "report.md"
CLI_VERSION = re.search(r"<artifactId>aiv-gate</artifactId>\s*<version>([^<]+)</version>",
                        (ROOT / "pom.xml").read_text(encoding="utf-8")).group(1)
JAR = Path(os.environ.get("AIV_BENCH_JAR") or ROOT / "aiv-cli" / "target" / f"aiv-cli-{CLI_VERSION}.jar")
CLI_LABEL = os.environ.get("AIV_BENCH_CLI_LABEL", "aiv-cli 3.0.1")
WORKERS = int(os.environ.get("AIV_BENCH_WORKERS", "6") or "6")
LIMIT = int(os.environ.get("AIV_BENCH_LIMIT", "0") or "0")
# "error": score only the PRs whose row in rows.jsonl is an error, into rows-rescored.jsonl.
RESCORE = os.environ.get("AIV_BENCH_RESCORE", "")
ERROR_LINE = re.compile(r"ERROR \S+ - ([^\r\n]*)")


def sh(args: list[str], cwd: Path | None = None, env: dict | None = None, timeout: int = 120) -> tuple[int, str, str]:
    p = subprocess.run(
        args,
        cwd=str(cwd) if cwd else None,
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )
    return p.returncode, p.stdout, p.stderr


CARET_ESCAPE = re.compile(r"\\\^([@A-Z\[\\\]^_?])")


def restore_caret_escapes(patch: str) -> str:
    """GitHub's REST `patch` field renders a Java escape such as \\u0000 as \\^@ (caret notation).

    The real source holds the \\uXXXX escape, so map it back before applying the patch.
    """
    return CARET_ESCAPE.sub(lambda m: "\\u%04X" % (ord(m.group(1)) ^ 0x40), patch)


def git_show_bytes(sha: str, rel_path: str) -> bytes | None:
    if not sha or not rel_path:
        return None
    p = subprocess.run(
        ["git", "--git-dir", str(REPO_GIT), "show", f"{sha}:{rel_path}"],
        capture_output=True,
        timeout=30,
    )
    if p.returncode != 0:
        return None
    return p.stdout


PY_MANIFESTS = ("pyproject.toml", "requirements.txt", "uv.lock", "poetry.lock", "pdm.lock")


def write_python_manifests(tmp: Path, sha: str, files: list[dict]) -> None:
    """Copy the Python manifests above each changed .py file, and the src-layout package
    directories, from the base commit.

    The rebuild holds only the changed files; a real checkout also has the package manifests and
    package directories the dependency gate reads.
    """
    dirs: set[str] = set()
    for f in files:
        name = f.get("filename") or ""
        if name.endswith(".py"):
            parts = name.split("/")[:-1]
            dirs.update("/".join(parts[:i]) for i in range(len(parts) + 1))
    if not dirs:
        return
    # src-layout package directories (pkg/src/<name>), which the dependency gate treats as first-party.
    p = subprocess.run(["git", "--git-dir", str(REPO_GIT), "ls-tree", "-r", "-d", "--name-only", sha],
                       capture_output=True, text=True, timeout=60)
    for line in p.stdout.splitlines() if p.returncode == 0 else []:
        parts = line.split("/")
        if len(parts) >= 2 and parts[-2] == "src" and len(parts) <= 5:
            (tmp / line).mkdir(parents=True, exist_ok=True)
    for d in sorted(dirs):
        for manifest in PY_MANIFESTS:
            rel = f"{d}/{manifest}" if d else manifest
            target = tmp / rel
            if target.exists():
                continue
            raw = git_show_bytes(sha, rel)
            if raw is not None:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(raw)


def outcome_of(pr: dict) -> str:
    if pr.get("merged_at"):
        return "merged"
    if pr.get("state") == "open":
        return "open"
    return "closed_unmerged"


def parse_gate_report(data: dict) -> dict:
    blocking = []
    advisory = []
    skipped = []
    blocking_rules = []
    advisory_rules = []
    for gate in data.get("gates") or []:
        gid = gate.get("id") or ""
        msg = gate.get("message") or ""
        findings = gate.get("findings") or []
        rules = [f.get("rule_id") for f in findings if f.get("rule_id")]
        if gate.get("blocks_ci"):
            blocking.append(gid)
            blocking_rules.extend(rules or [gid])
        elif findings or (not gate.get("passed", True)):
            advisory.append(gid)
            advisory_rules.extend(rules or [gid])
        elif "skip" in msg.lower():
            skipped.append(gid)
    return {
        "passed": bool(data.get("passed")),
        "blocking_gates": sorted(set(blocking)),
        "advisory_gates": sorted(set(advisory)),
        "skipped_gates": sorted(set(skipped)),
        "blocking_rules": sorted(set(blocking_rules)),
        "advisory_rules": sorted(set(advisory_rules)),
    }


def score_one(pr_path: Path) -> dict:
    t0 = time.time()
    pr = json.loads(pr_path.read_text(encoding="utf-8"))
    num = int(pr["number"])
    base_sha = pr.get("base_sha") or ""
    files = pr.get("files") or []
    outcome = outcome_of(pr)

    base_row = {
        "number": num,
        "outcome": outcome,
        "state": pr.get("state") or "",
        "draft": bool(pr.get("draft")),
        "created_at": pr.get("created_at") or "",
        "author": pr.get("author") or "",
        "author_association": pr.get("author_association") or "",
        "title": pr.get("title") or "",
        "html_url": pr.get("html_url") or "",
        "file_count": len(files),
    }

    patchable = [f for f in files if f.get("patch") and f.get("filename")]
    if not patchable:
        return {**base_row, "status": "unscored", "reason": "no_text_patch", "elapsed_ms": int((time.time() - t0) * 1000)}

    tmp = Path(tempfile.mkdtemp(prefix=f"aiv-ice-{num}-"))
    try:
        sh(["git", "init", "-q"], cwd=tmp)
        sh(["git", "config", "user.email", "bench@example.com"], cwd=tmp)
        sh(["git", "config", "user.name", "bench"], cwd=tmp)
        sh(["git", "config", "core.autocrlf", "false"], cwd=tmp)

        shutil.copytree(POLICY_DIR, tmp / ".aiv")

        # Materialize base files from local bare clone
        patch_parts: list[str] = []
        missing_base = 0
        for f in patchable:
            fname = f["filename"]
            status = f.get("status") or "modified"
            prev = f.get("previous_filename") or fname
            if status != "added":
                raw = git_show_bytes(base_sha, prev)
                if raw is None:
                    missing_base += 1
                    continue
                target = tmp / prev
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(raw)
            header_a = "/dev/null" if status == "added" else f"a/{prev}"
            header_b = "/dev/null" if status == "removed" else f"b/{fname}"
            patch_text = restore_caret_escapes(f["patch"])
            if not patch_text.endswith("\n"):
                patch_text += "\n"
            patch_parts.append(f"diff --git a/{prev} b/{fname}\n--- {header_a}\n+++ {header_b}\n{patch_text}")

        if not patch_parts:
            return {
                **base_row,
                "status": "unscored",
                "reason": f"missing_base_files({missing_base})",
                "elapsed_ms": int((time.time() - t0) * 1000),
            }

        write_python_manifests(tmp, base_sha, patchable)
        sh(["git", "add", "-A"], cwd=tmp)
        rc, _, err = sh(["git", "commit", "-q", "-m", "base"], cwd=tmp)
        if rc != 0:
            return {**base_row, "status": "error", "reason": f"base_commit_failed:{err[:160]}", "elapsed_ms": int((time.time() - t0) * 1000)}
        _, base_oid, _ = sh(["git", "rev-parse", "HEAD"], cwd=tmp)
        base_oid = base_oid.strip()

        patch_file = tmp / "_pr.patch"
        patch_file.write_bytes("".join(patch_parts).replace("\r\n", "\n").encode("utf-8"))
        rc, _, err = sh(["git", "apply", "--whitespace=nowarn", "--reject", str(patch_file)], cwd=tmp)
        patch_file.unlink(missing_ok=True)
        # A rejected hunk leaves a file that matches neither base nor head; scoring it reports
        # problems that exist only in the rebuild.
        rejected = sorted(tmp.rglob("*.rej"))
        if rejected:
            return {**base_row, "status": "unscored", "reason": f"patch_apply_partial({len(rejected)})",
                    "elapsed_ms": int((time.time() - t0) * 1000)}

        sh(["git", "add", "-A"], cwd=tmp)
        rc_diff, stat_out, _ = sh(["git", "diff", "--cached", "--stat"], cwd=tmp)
        if not stat_out.strip():
            return {**base_row, "status": "unscored", "reason": "patch_apply_empty", "elapsed_ms": int((time.time() - t0) * 1000)}

        rc, _, err = sh(["git", "commit", "-q", "-m", "head"], cwd=tmp)
        if rc != 0:
            return {**base_row, "status": "error", "reason": f"head_commit_failed:{err[:160]}", "elapsed_ms": int((time.time() - t0) * 1000)}

        report_json = tmp / "aiv-report.json"
        env = dict(os.environ)
        env["AIV_PR_TITLE"] = pr.get("title") or ""
        env["AIV_PR_BODY"] = pr.get("body") or ""
        env["AIV_PR_AUTHOR"] = pr.get("author") or ""
        rc, out, err = sh(
            [
                "java",
                "-jar",
                str(JAR),
                "--workspace",
                str(tmp),
                "--diff",
                base_oid,
                "--head",
                "HEAD",
                "--output-json",
                str(report_json),
            ],
            cwd=tmp,
            env=env,
            timeout=120,
        )
        if not report_json.is_file():
            errors = ERROR_LINE.findall(f"{err}\n{out}") or (err or out).strip().splitlines()[-1:]
            return {
                **base_row,
                "status": "error",
                "reason": f"cli_rc_{rc}:{(errors[-1] if errors else '')[:240]}",
                "elapsed_ms": int((time.time() - t0) * 1000),
            }
        data = json.loads(report_json.read_text(encoding="utf-8"))
        view = parse_gate_report(data)
        verdict = "blocked" if not view["passed"] else "passed"
        return {
            **base_row,
            "status": verdict,
            "missing_base_files": missing_base,
            **view,
            "elapsed_ms": int((time.time() - t0) * 1000),
        }
    except subprocess.TimeoutExpired:
        return {**base_row, "status": "error", "reason": "timeout", "elapsed_ms": int((time.time() - t0) * 1000)}
    except Exception as e:
        return {**base_row, "status": "error", "reason": f"exc:{e}", "elapsed_ms": int((time.time() - t0) * 1000)}
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def write_summary(rows: list[dict]) -> None:
    by_status = Counter(r["status"] for r in rows)
    by_outcome = defaultdict(Counter)
    blocking_gate_counts = Counter()
    blocking_rule_counts = Counter()
    advisory_gate_counts = Counter()
    advisory_rule_counts = Counter()
    blocked_by_outcome = Counter()
    for r in rows:
        by_outcome[r["outcome"]][r["status"]] += 1
        if r["status"] == "blocked":
            blocked_by_outcome[r["outcome"]] += 1
        for g in r.get("blocking_gates") or []:
            blocking_gate_counts[g] += 1
        for rule in r.get("blocking_rules") or []:
            blocking_rule_counts[rule] += 1
        for g in r.get("advisory_gates") or []:
            advisory_gate_counts[g] += 1
        for rule in r.get("advisory_rules") or []:
            advisory_rule_counts[rule] += 1

    summary = {
        "cli": CLI_LABEL,
        "repo": BENCH_REPO,
        "total_rows": len(rows),
        "by_status": dict(by_status),
        "by_outcome": {k: dict(v) for k, v in by_outcome.items()},
        "top_blocking_gates": blocking_gate_counts.most_common(20),
        "top_blocking_rules": blocking_rule_counts.most_common(25),
        "top_advisory_gates": advisory_gate_counts.most_common(25),
        "top_advisory_rules": advisory_rule_counts.most_common(30),
    }
    SUMMARY.write_text(json.dumps(summary, indent=2), encoding="utf-8")


def read_rows(path: Path) -> list[dict]:
    if not path.is_file():
        return []
    return [json.loads(l) for l in path.read_text(encoding="utf-8").splitlines() if l.strip()]


def rescore_errors() -> int:
    rows = read_rows(ROWS)
    rescored = {int(r["number"]): r for r in read_rows(RESCORED_ROWS)}
    todo_nums = sorted((int(r["number"]) for r in rows if r["status"] == "error"), reverse=True)
    if LIMIT > 0:
        todo_nums = todo_nums[:LIMIT]
    print(f"Rescoring {len(todo_nums)} error rows with {JAR} (workers={WORKERS}).", flush=True)
    t0 = time.time()
    counts = Counter()
    with ThreadPoolExecutor(max_workers=WORKERS) as pool:
        futs = [pool.submit(score_one, PRS_DIR / f"{n}.json") for n in todo_nums]
        for i, fut in enumerate(as_completed(futs), 1):
            row = fut.result()
            rescored[int(row["number"])] = row
            counts[row["status"]] += 1
            if i % 25 == 0 or i == len(futs):
                print(f"rescored {i}/{len(futs)} {dict(counts)} elapsed={time.time() - t0:.1f}s", flush=True)
    RESCORED_ROWS.write_text(
        "".join(json.dumps(rescored[n], sort_keys=True) + "\n" for n in sorted(rescored, reverse=True)),
        encoding="utf-8", newline="\n")
    write_summary([rescored.get(int(r["number"]), r) for r in rows])
    print(f"Wrote {RESCORED_ROWS} and {SUMMARY}", flush=True)
    return 0


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    if RESCORE == "error":
        return rescore_errors()
    seen: set[int] = set()
    existing_rows: list[dict] = []
    if ROWS.is_file():
        for line in ROWS.read_text(encoding="utf-8").splitlines():
            if line.strip():
                row = json.loads(line)
                seen.add(int(row["number"]))
                existing_rows.append(row)

    pr_files = sorted(PRS_DIR.glob("*.json"), key=lambda p: int(p.stem), reverse=True)
    todo = [p for p in pr_files if int(p.stem) not in seen]
    if LIMIT > 0:
        todo = todo[:LIMIT]
    print(f"Found {len(pr_files)} stored PRs, {len(seen)} already scored, {len(todo)} to score (workers={WORKERS}).", flush=True)

    lock = threading.Lock()
    t0 = time.time()
    counts = Counter(r["status"] for r in existing_rows)
    with ROWS.open("a", encoding="utf-8") as f:
        with ThreadPoolExecutor(max_workers=WORKERS) as pool:
            futs = {pool.submit(score_one, p): p for p in todo}
            for i, fut in enumerate(as_completed(futs), 1):
                row = fut.result()
                with lock:
                    f.write(json.dumps(row) + "\n")
                    f.flush()
                    existing_rows.append(row)
                    counts[row["status"]] += 1
                if i % 50 == 0 or i == len(todo):
                    dt = time.time() - t0
                    print(
                        f"scored {i}/{len(todo)} total={len(existing_rows)} "
                        f"blocked={counts['blocked']} passed={counts['passed']} "
                        f"unscored={counts['unscored']} error={counts['error']} elapsed={dt:.1f}s",
                        flush=True,
                    )
    write_summary(existing_rows)
    print(f"Wrote {SUMMARY}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
