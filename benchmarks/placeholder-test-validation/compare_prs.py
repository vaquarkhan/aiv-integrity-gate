"""Score GitHub PRs with two AIV jars and compare their findings.

Usage:
    python compare_prs.py BEFORE_JAR AFTER_JAR OWNER/REPO PR [PR ...]

For each PR the script fetches the changed files at the PR head and their patches with `gh api`,
builds one `aiv verify` request (files plus rawDiff), and runs both jars in an empty git workspace
with the default policy. It prints each verdict, the invariant.placeholder-test findings, the
flagged lines, and every finding that one jar reports and the other does not.

The workspace holds only the request, so gates that read the rest of the repository (for example
first-party imports) see less than a full checkout. Both jars see the same input.
"""
import base64
import json
import os
import re
import subprocess
import sys
import tempfile

TAUTOLOGY_HINT = re.compile(
    r"(?i)assert\s*true|assertTrue\s*\(\s*true|assertEquals\s*\(\s*true\s*,\s*true|expect\s*\(\s*true")


def gh(path):
    out = subprocess.run(["gh", "api", path], capture_output=True)
    if out.returncode != 0:
        raise RuntimeError(f"gh api {path}: {out.stderr.decode('utf-8', 'replace').strip()}")
    return json.loads(out.stdout.decode("utf-8"))


def changed_files(repo, pr):
    files, page = [], 1
    while True:
        batch = gh(f"repos/{repo}/pulls/{pr}/files?per_page=100&page={page}")
        files.extend(batch)
        if len(batch) < 100:
            return files
        page += 1


def build_request(repo, pr):
    info = gh(f"repos/{repo}/pulls/{pr}")
    head = info["head"]["sha"]
    files, raw = [], []
    for f in changed_files(repo, pr):
        path, status = f["filename"], f["status"]
        if status == "removed":
            files.append({"path": path, "changeType": "DELETED", "content": ""})
        else:
            blob = gh(f"repos/{repo}/contents/{path}?ref={head}")
            content = base64.b64decode(blob["content"]).decode("utf-8", errors="replace")
            files.append({"path": path, "changeType": "ADDED" if status == "added" else "MODIFIED",
                          "content": content})
        if f.get("patch") is not None:
            old = "/dev/null" if status == "added" else f"a/{path}"
            new = "/dev/null" if status == "removed" else f"b/{path}"
            raw.append(f"diff --git a/{path} b/{path}\n--- {old}\n+++ {new}\n{f['patch']}\n")
    return info, {"artifact": {"baseRef": info["base"]["sha"], "headRef": head,
                               "rawDiff": "".join(raw), "files": files}}


def run(jar, request_path, workspace):
    out = subprocess.run(["java", "-jar", jar, "verify", "--request", request_path, "--workspace", workspace],
                         capture_output=True)
    verdict = json.loads(out.stdout.decode("utf-8", errors="replace"))
    findings = {(g["id"], f["rule_id"], f["file"]) for g in verdict["gates"] for f in g.get("findings", [])}
    return verdict, findings


def main():
    before_jar, after_jar, repo, prs = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
    for pr in prs:
        info, request = build_request(repo, pr)
        with tempfile.TemporaryDirectory() as ws, tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["git", "init", "-q", ws], check=True)
            req = os.path.join(tmp, "request.json")
            with open(req, "w", encoding="utf-8") as handle:
                json.dump(request, handle)
            results = {label: run(jar, req, ws) for label, jar in (("before", before_jar), ("after", after_jar))}
        print(f"== {repo}#{pr}: {info['title']}")
        flagged = {f[2] for f in results["before"][1] | results["after"][1] if f[1] == "invariant.placeholder-test"}
        for f in request["artifact"]["files"]:
            if f["path"] in flagged:
                for line in f["content"].splitlines():
                    if TAUTOLOGY_HINT.search(line):
                        print(f"    {f['path'].rsplit('/', 1)[-1]}: {line.strip()[:160]}")
        for label, (verdict, findings) in results.items():
            hard = sorted({g["id"] for g in verdict["gates"] if not g["passed"] and g.get("blocks_ci")})
            placeholder = sorted(f[2] for f in findings if f[1] == "invariant.placeholder-test")
            print(f"  {label}: verdict={verdict['verdict']} blocking_gates={hard} placeholder-test={placeholder}")
        print(f"  only before: {sorted(results['before'][1] - results['after'][1])}")
        print(f"  only after:  {sorted(results['after'][1] - results['before'][1])}")


if __name__ == "__main__":
    main()
