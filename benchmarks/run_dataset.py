"""Validate and run the planned benchmark manifests in demos/planned-benchmarks.

Validate only (no network, used by CI):
  python benchmarks/run_dataset.py --manifest demos/planned-benchmarks/datasets.json --validate-only

Run the independent holdout suites:
  python benchmarks/run_dataset.py --manifest demos/planned-benchmarks/datasets.json \
      --jar aiv-cli.jar --output results/ [--ecosystem python] [--phase0] [--as-of 2026-12-01] [--policy DIR]

Needs git, java and an authenticated gh CLI. Each ecosystem is written to <output>/<ecosystem>/ and
summarized on its own. Runs resume: PRs already in results.jsonl are not scored again. The mutation-recall
and historical-regression manifests are validated but not run here; they are reported separately.
"""
from __future__ import annotations

import argparse
import calendar
import datetime as dt
import hashlib
import html
import json
import os
import re
import shutil
import subprocess
import sys
import time
from collections import Counter, defaultdict
from pathlib import Path

NUMBER = (int, float)
INDEX_SCHEMA = {"schema_version": int, "tracking_issue": str, "status": str, "target_aiv_release": str,
                "reporting_rule": str, "independent_holdout_suites": list, "mutation_recall_manifest": str,
                "historical_regression_manifest": str}
SUITE_SCHEMA = {"ecosystem": str, "label": str, "manifest": str, "results_dir": str, "total_repos": int,
                "total_prs": int}
ECOSYSTEM_SCHEMA = {"schema_version": int, "ecosystem": str, "label": str, "total_repos": int, "total_prs": int,
                    "target_aiv_release": str, "tracking_issue": str, "status": str,
                    "phase0_smoke_prs_per_repo": int, "phase0_max_error_rate": NUMBER,
                    "phase2_pass_sample_per_repo": int, "sampling_window": str, "bot_cap_ratio": NUMBER,
                    "cohorts": list, "ground_truth_labels": list, "results_dir": str, "report_path": str,
                    "repositories": list}
REPO_SCHEMA = {"repo": str, "ecosystem": str, "pr_count": int, "merged": int, "closed_unmerged": int, "why": str}
MUTATION_SCHEMA = {"schema_version": int, "tracking_issue": str, "status": str, "results_dir": str,
                   "report_path": str, "total_cases": int, "metric_name": str, "classes": list}
CLASS_SCHEMA = {"defect_class": str, "cases": int}
HISTORICAL_SCHEMA = {"schema_version": int, "tracking_issue": str, "role": str, "datasets": list}
HISTORICAL_DATASET_SCHEMA = {"repo": str, "pr_count": int, "role": str}
COHORTS = {"human", "dependency_bots", "project_automation", "unknown_or_bot_like"}
DEPENDENCY_BOTS = {"dependabot[bot]", "dependabot-preview[bot]", "renovate[bot]", "pyup-bot", "greenkeeper[bot]"}
REPO_NAME = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")


def check_shape(obj, schema, where, errors):
    """Append an error for a non-object, a missing or unknown key, or a value of the wrong type."""
    if not isinstance(obj, dict):
        errors.append(f"{where}: expected an object")
        return False
    for key in sorted(set(obj) - set(schema)):
        errors.append(f"{where}: unknown key {key!r}")
    for key, kind in schema.items():
        if key not in obj:
            errors.append(f"{where}: missing key {key!r}")
        elif isinstance(obj[key], bool) or not isinstance(obj[key], kind):
            errors.append(f"{where}: {key!r} has the wrong type")
    return not any(e.startswith(where + ":") for e in errors)


def load_json(path, errors):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        errors.append(f"{path.as_posix()}: cannot read JSON ({error})")
        return None


def validate_ecosystem(path, suite, seen_repos, errors):
    where = path.as_posix()
    manifest = load_json(path, errors)
    if manifest is None or not check_shape(manifest, ECOSYSTEM_SCHEMA, where, errors):
        return None
    for key in ("ecosystem", "label", "total_repos", "total_prs"):
        if manifest[key] != suite[key]:
            errors.append(f"{where}: {key} is {manifest[key]!r} but datasets.json says {suite[key]!r}")
    if f"{Path(suite['manifest']).parent.as_posix()}/{manifest['results_dir']}" != suite["results_dir"]:
        errors.append(f"{where}: results_dir does not match datasets.json {suite['results_dir']!r}")
    if not manifest["report_path"].startswith(manifest["results_dir"] + "/"):
        errors.append(f"{where}: report_path must be inside results_dir")
    if not 0 < manifest["phase0_max_error_rate"] < 1 or not 0 <= manifest["bot_cap_ratio"] < 1:
        errors.append(f"{where}: phase0_max_error_rate and bot_cap_ratio must be fractions")
    if set(manifest["cohorts"]) != COHORTS:
        errors.append(f"{where}: cohorts must be exactly {sorted(COHORTS)}")
    repos = manifest["repositories"]
    for index, repo in enumerate(repos):
        rwhere = f"{where} repositories[{index}]"
        if not check_shape(repo, REPO_SCHEMA, rwhere, errors):
            continue
        if not REPO_NAME.match(repo["repo"]):
            errors.append(f"{rwhere}: repo must be owner/name")
        if repo["ecosystem"] != manifest["ecosystem"]:
            errors.append(f"{rwhere}: ecosystem {repo['ecosystem']!r} is not {manifest['ecosystem']!r}")
        if repo["pr_count"] != repo["merged"] + repo["closed_unmerged"]:
            errors.append(f"{rwhere}: pr_count {repo['pr_count']} != merged + closed_unmerged")
        if repo["repo"] in seen_repos:
            errors.append(f"{rwhere}: {repo['repo']} is already in another holdout suite")
        seen_repos.add(repo["repo"])
    if manifest["total_repos"] != len(repos):
        errors.append(f"{where}: total_repos {manifest['total_repos']} but {len(repos)} repositories listed")
    counted = sum(r.get("pr_count", 0) for r in repos if isinstance(r, dict))
    if manifest["total_prs"] != counted:
        errors.append(f"{where}: total_prs {manifest['total_prs']} but repositories sum to {counted}")
    return manifest


def validate_readme(path, suites, mutation, historical, errors):
    text = path.read_text(encoding="utf-8")
    where = path.as_posix()
    repos = sum(s["total_repos"] for s in suites)
    prs = sum(s["total_prs"] for s in suites)
    if f"({repos} repos, {prs:,} PRs)" not in text:
        errors.append(f"{where}: holdout heading must say ({repos} repos, {prs:,} PRs)")
    for suite in suites:
        row = re.search(rf"^\| `{re.escape(suite['ecosystem'])}/` \|[^|]*\|([^|]*)\|\s*([\d,]+)\s*\|", text, re.M)
        if not row:
            errors.append(f"{where}: no table row for {suite['ecosystem']}/")
            continue
        listed = len(re.findall(r"`[^`]+/[^`]+`", row.group(1)))
        if listed != suite["total_repos"] or int(row.group(2).replace(",", "")) != suite["total_prs"]:
            errors.append(f"{where}: {suite['ecosystem']}/ row does not match its manifest counts")
    if mutation and f"{mutation['total_cases']:,} cases" not in text:
        errors.append(f"{where}: mutation-recall row must say {mutation['total_cases']:,} cases")
    if historical:
        total = sum(d.get("pr_count", 0) for d in historical["datasets"] if isinstance(d, dict))
        if f"{total:,} PRs" not in text:
            errors.append(f"{where}: historical-regression row must say {total:,} PRs")


def validate(index_path):
    """Return (errors, index, {ecosystem: manifest}) for the planned benchmark manifests."""
    errors = []
    root = index_path.parent
    index = load_json(index_path, errors)
    if index is None or not check_shape(index, INDEX_SCHEMA, index_path.as_posix(), errors):
        return errors, index, {}
    manifests, seen, suites = {}, set(), []
    for position, suite in enumerate(index["independent_holdout_suites"]):
        if not check_shape(suite, SUITE_SCHEMA, f"{index_path.as_posix()} suites[{position}]", errors):
            continue
        if suite["ecosystem"] in manifests:
            errors.append(f"{index_path.as_posix()}: duplicate ecosystem {suite['ecosystem']!r}")
            continue
        suites.append(suite)
        manifest = validate_ecosystem(root / suite["manifest"], suite, seen, errors)
        if manifest is not None:
            manifests[suite["ecosystem"]] = manifest
    mutation = load_json(root / index["mutation_recall_manifest"], errors)
    mwhere = (root / index["mutation_recall_manifest"]).as_posix()
    if mutation is not None and check_shape(mutation, MUTATION_SCHEMA, mwhere, errors):
        classes = mutation["classes"]
        for position, entry in enumerate(classes):
            check_shape(entry, CLASS_SCHEMA, f"{mwhere} classes[{position}]", errors)
        names = [c.get("defect_class") for c in classes if isinstance(c, dict)]
        if len(names) != len(set(names)):
            errors.append(f"{mwhere}: duplicate defect_class")
        cases = sum(c.get("cases", 0) for c in classes if isinstance(c, dict))
        if cases != mutation["total_cases"]:
            errors.append(f"{mwhere}: total_cases {mutation['total_cases']} but classes sum to {cases}")
    else:
        mutation = None
    historical = load_json(root / index["historical_regression_manifest"], errors)
    hwhere = (root / index["historical_regression_manifest"]).as_posix()
    if historical is not None and check_shape(historical, HISTORICAL_SCHEMA, hwhere, errors):
        for position, entry in enumerate(historical["datasets"]):
            check_shape(entry, HISTORICAL_DATASET_SCHEMA, f"{hwhere} datasets[{position}]", errors)
        names = [d.get("repo") for d in historical["datasets"] if isinstance(d, dict)]
        if len(names) != len(set(names)):
            errors.append(f"{hwhere}: duplicate repo")
        overlap = sorted(seen.intersection(names))
        if overlap:
            errors.append(f"{hwhere}: {overlap} also appear in the independent holdout")
    else:
        historical = None
    readme = root / "README.md"
    if readme.is_file():
        validate_readme(readme, suites, mutation, historical, errors)
    return errors, index, manifests


def month_windows(as_of):
    """The 12 complete calendar months before as_of, oldest first, as (first_day, last_day)."""
    year, month = as_of.year, as_of.month
    windows = []
    for _ in range(12):
        month -= 1
        if month == 0:
            year, month = year - 1, 12
        windows.append((dt.date(year, month, 1), dt.date(year, month, calendar.monthrange(year, month)[1])))
    return list(reversed(windows))


def cohort_of(login, user_type=""):
    login = login or ""
    if login.lower() in DEPENDENCY_BOTS:
        return "dependency_bots"
    if login.endswith("[bot]") or user_type == "Bot":
        return "project_automation"
    if re.search(r"(^|[-_])bot($|[-_])|bot$|automation", login, re.I):
        return "unknown_or_bot_like"
    return "human"


def select_prs(candidates, target, bot_cap):
    """Take target PRs round-robin across months (lowest number first), with at most bot_cap non-human PRs."""
    by_month = defaultdict(list)
    for pr in sorted(candidates, key=lambda c: c["number"]):
        by_month[pr["month"]].append(pr)
    queues = [by_month[m] for m in sorted(by_month)]
    chosen, bots = [], 0
    while len(chosen) < target and any(queues):
        for queue in queues:
            while queue and len(chosen) < target:
                pr = queue.pop(0)
                if pr["cohort"] != "human":
                    if bots >= bot_cap:
                        continue
                    bots += 1
                chosen.append(pr)
                break
    return sorted(chosen, key=lambda c: c["number"])


def run(args, cwd=None, timeout=600):
    done = subprocess.run(args, cwd=cwd, capture_output=True, text=True, encoding="utf-8", errors="replace",
                          timeout=timeout)
    if done.returncode != 0:
        raise RuntimeError(f"{' '.join(args[:3])} failed: {(done.stderr or done.stdout).strip()[-300:]}")
    return done.stdout


class GitHub:
    """The network side of a run. Tests replace it with a fake."""

    def search_prs(self, repo, outcome, first, last, limit):
        state = "is:merged" if outcome == "merged" else "is:unmerged"
        query = f"repo:{repo} is:pr is:closed {state} closed:{first.isoformat()}..{last.isoformat()}"
        found = []
        for page in range(1, 11):
            time.sleep(2.1)  # the search API allows 30 requests a minute
            data = json.loads(run(["gh", "api", "-X", "GET", "search/issues", "-f", f"q={query}",
                                   "-f", "sort=created", "-f", "order=asc", "-f", "per_page=100",
                                   "-f", f"page={page}"]))
            items = data.get("items") or []
            found.extend({"number": i["number"], "login": (i.get("user") or {}).get("login", ""),
                          "user_type": (i.get("user") or {}).get("type", "")} for i in items)
            if len(items) < 100 or len(found) >= limit:
                return found[:limit]
        return found[:limit]

    def pull(self, repo, number):
        return json.loads(run(["gh", "api", f"repos/{repo}/pulls/{number}"]))

    def checkout(self, cache, repo, number, base_sha, head_sha):
        """Check out the PR head in a blobless clone under cache; return the merge-base to diff against."""
        work = cache / repo.replace("/", "__")
        if not (work / ".git").is_dir():
            work.parent.mkdir(parents=True, exist_ok=True)
            run(["git", "clone", "-q", "--filter=blob:none", "--no-checkout", f"https://github.com/{repo}.git",
                 str(work)], timeout=3600)
        run(["git", "fetch", "-q", "--filter=blob:none", "origin", base_sha, f"pull/{number}/head"], cwd=work)
        run(["git", "checkout", "-q", "--force", "--detach", head_sha], cwd=work, timeout=1800)
        return work, run(["git", "merge-base", base_sha, head_sha], cwd=work).strip()


def score_pr(github, jar, cache, out_dir, repo, pr, policy=None):
    """Run AIV on one PR and return its result row. Errors are rows, not exceptions."""
    row = {"repo": repo, "number": pr["number"], "outcome": pr["outcome"], "cohort": pr["cohort"]}
    started = time.time()
    try:
        meta = github.pull(repo, pr["number"])
        work, base = github.checkout(cache, repo, pr["number"], meta["base"]["sha"], meta["head"]["sha"])
        command = ["java", "-jar", str(jar), "--workspace", str(work), "--diff", base, "--head", meta["head"]["sha"]]
        if policy:
            shutil.copytree(policy, work / ".aiv", dirs_exist_ok=True)
            command.append("--config-from-workspace")
        report = out_dir / "reports" / f"{pr['number']}.json"
        report.parent.mkdir(parents=True, exist_ok=True)
        report.unlink(missing_ok=True)
        done = subprocess.run(command + ["--output-json", str(report)], capture_output=True, text=True,
                              encoding="utf-8", errors="replace", timeout=900,
                              env={**os.environ, "AIV_PR_TITLE": meta.get("title") or "",
                                   "AIV_PR_BODY": meta.get("body") or "",
                                   "AIV_PR_AUTHOR": (meta.get("user") or {}).get("login", "")})
        if not report.is_file():
            tail = (done.stderr or done.stdout).strip().splitlines()[-1:] or [""]
            return {**row, "status": "error", "reason": f"cli_rc_{done.returncode}:{tail[0][:200]}",
                    "elapsed_ms": int((time.time() - started) * 1000)}
        data = json.loads(report.read_text(encoding="utf-8"))
        gates = data.get("gates") or []
        blocking = sorted(g["id"] for g in gates if not g.get("passed", True) and g.get("blocks_ci", False))
        advisory = sorted(g["id"] for g in gates if not g.get("passed", True) and not g.get("blocks_ci", False))
        status = "blocked" if blocking else ("advisory" if advisory else "passed")
        return {**row, "status": status, "blocking_gates": blocking, "advisory_gates": advisory,
                "fully_checked": data.get("fully_checked"), "elapsed_ms": int((time.time() - started) * 1000)}
    except Exception as error:  # noqa: BLE001 - one PR's failure is recorded and the run continues
        return {**row, "status": "error", "reason": str(error)[:300], "elapsed_ms": int((time.time() - started) * 1000)}


def summarize(rows, manifest):
    """Counts per repository, outcome and cohort. No pooled accuracy: precision needs ground-truth labels."""
    status = Counter(r["status"] for r in rows)
    attempted = len(rows)
    return {
        "ecosystem": manifest["ecosystem"],
        "prs": attempted,
        "status": dict(sorted(status.items())),
        "error_rate": round(status["error"] / attempted, 4) if attempted else 0.0,
        "by_repo": {repo: dict(sorted(Counter(r["status"] for r in rows if r["repo"] == repo).items()))
                    for repo in sorted({r["repo"] for r in rows})},
        "by_outcome": {o: dict(sorted(Counter(r["status"] for r in rows if r["outcome"] == o).items()))
                       for o in sorted({r["outcome"] for r in rows})},
        "by_cohort": {c: dict(sorted(Counter(r["status"] for r in rows if r["cohort"] == c).items()))
                      for c in sorted({r["cohort"] for r in rows})},
        "ground_truth_labels": manifest["ground_truth_labels"],
        "note": "Label rows with ground_truth_labels before computing precision. Report each ecosystem separately.",
    }


def render_report_html(summary, rows, manifest, phase0=False):
    """Standalone HTML report for one ecosystem. Never pools ecosystems or claims precision without labels."""
    esc = html.escape
    mode = "Phase 0 smoke" if phase0 else "Full holdout"
    title = f"AIV Benchmark Report: {manifest['label']} ({mode})"
    status = summary["status"]

    def status_cells(counts):
        total = sum(counts.values())
        return "".join(f"<td>{counts.get(k, 0)}</td>" for k in ("passed", "advisory", "blocked", "error")) + f"<td>{total}</td>"

    sample = summary.get("sample") or {}
    repo_rows = "".join(
        f"<tr><td><code>{esc(r)}</code></td>"
        f"<td>{sample.get(r, {}).get('selected', 0)} / {sample.get(r, {}).get('requested', 0)}</td>"
        f"{status_cells(c)}</tr>"
        for r, c in summary["by_repo"].items()
    )
    outcome_rows = "".join(
        f"<tr><td><code>{esc(k)}</code></td>{status_cells(c)}</tr>"
        for k, c in summary["by_outcome"].items()
    )
    cohort_rows = "".join(
        f"<tr><td><code>{esc(k)}</code></td>{status_cells(c)}</tr>"
        for k, c in summary["by_cohort"].items()
    )
    error_rows = "".join(
        f"<tr><td><code>{esc(r['repo'])}#{r['number']}</code></td><td><code>{esc(r.get('reason', ''))}</code></td></tr>"
        for r in rows if r.get("status") == "error"
    )
    err_section = (
        f"<h2>Errors ({status.get('error', 0)})</h2>"
        f"<table><thead><tr><th>PR</th><th>Reason</th></tr></thead><tbody>{error_rows}</tbody></table>"
        if error_rows else "<p>No scoring errors recorded.</p>"
    )
    return (
        "<!doctype html><html lang='en'><head><meta charset='utf-8'>"
        f"<meta name='viewport' content='width=device-width,initial-scale=1'><title>{esc(title)}</title>"
        "<style>body{font-family:system-ui,-apple-system,sans-serif;max-width:1040px;margin:2rem auto;padding:0 1rem;color:#111827;line-height:1.5}"
        "table{border-collapse:collapse;width:100%;margin:1rem 0}th,td{border:1px solid #d1d5db;padding:.45rem .65rem;text-align:left}"
        "th{background:#f3f4f6}.kpis{display:flex;gap:1rem;flex-wrap:wrap;margin:1rem 0}.kpi{border:1px solid #d1d5db;border-radius:8px;padding:.75rem 1rem;min-width:120px}"
        ".kpi .n{font-size:1.5rem;font-weight:700}.note{background:#f9fafb;border-left:4px solid #2563eb;padding:.75rem 1rem;margin:1rem 0}</style>"
        f"</head><body><h1>{esc(title)}</h1>"
        f"<p>Ecosystem: <code>{esc(manifest['ecosystem'])}</code> | Mode: {esc(mode)} | PRs scored: {summary['prs']} | Error rate: {summary['error_rate']:.2%}</p>"
        "<div class='kpis'>"
        f"<div class='kpi'><div class='n'>{status.get('passed', 0)}</div><div>Passed</div></div>"
        f"<div class='kpi'><div class='n'>{status.get('advisory', 0)}</div><div>Advisory</div></div>"
        f"<div class='kpi'><div class='n'>{status.get('blocked', 0)}</div><div>Blocked</div></div>"
        f"<div class='kpi'><div class='n'>{status.get('error', 0)}</div><div>Errors</div></div>"
        "</div>"
        f"<div class='note'>{esc(summary['note'])}</div>"
        "<h2>By repository</h2><table><thead><tr><th>Repository</th><th>Selected / Requested</th><th>Passed</th><th>Advisory</th><th>Blocked</th><th>Error</th><th>Total</th></tr></thead>"
        f"<tbody>{repo_rows}</tbody></table>"
        "<h2>By outcome</h2><table><thead><tr><th>Outcome</th><th>Passed</th><th>Advisory</th><th>Blocked</th><th>Error</th><th>Total</th></tr></thead>"
        f"<tbody>{outcome_rows}</tbody></table>"
        "<h2>By cohort</h2><table><thead><tr><th>Cohort</th><th>Passed</th><th>Advisory</th><th>Blocked</th><th>Error</th><th>Total</th></tr></thead>"
        f"<tbody>{cohort_rows}</tbody></table>"
        f"{err_section}</body></html>\n"
    )


def select_for_repo(github, entry, manifest, as_of, out_dir):
    """Choose (or reload) the PR sample for one repository and save it to selection.json."""
    saved = out_dir / "selection.json"
    if saved.is_file():
        return json.loads(saved.read_text(encoding="utf-8"))["prs"]
    months = month_windows(as_of)
    bot_cap = int(entry["pr_count"] * manifest["bot_cap_ratio"])
    chosen = []
    for outcome in ("merged", "closed_unmerged"):
        target = entry[outcome]
        if target == 0:
            continue
        per_month = -(-target // len(months)) * 3
        candidates = []
        for first, last in months:
            for item in github.search_prs(entry["repo"], outcome, first, last, per_month):
                candidates.append({"number": item["number"], "outcome": outcome, "month": first.isoformat()[:7],
                                   "cohort": cohort_of(item["login"], item["user_type"])})
        used = sum(1 for c in chosen if c["cohort"] != "human")
        chosen.extend(select_prs(candidates, target, max(bot_cap - used, 0)))
    out_dir.mkdir(parents=True, exist_ok=True)
    saved.write_text(json.dumps({"repo": entry["repo"], "as_of": as_of.isoformat(), "requested": entry["pr_count"],
                                 "prs": chosen}, indent=2) + "\n", encoding="utf-8")
    return chosen


def phase0_slice(prs, entry, size):
    """Take size PRs with merged and closed_unmerged in the repository's sampling ratio."""
    merged = [p for p in prs if p["outcome"] == "merged"]
    closed = [p for p in prs if p["outcome"] == "closed_unmerged"]
    take_merged = min(len(merged), round(size * entry["merged"] / entry["pr_count"])) if entry["pr_count"] else 0
    take_closed = min(len(closed), size - take_merged)
    take_merged = min(len(merged), size - take_closed)
    return sorted(merged[:take_merged] + closed[:take_closed], key=lambda p: p["number"])


def run_ecosystem(github, manifest, jar, output, cache, as_of, phase0=False, policy=None, log=print):
    eco_dir = output / manifest["ecosystem"]
    eco_dir.mkdir(parents=True, exist_ok=True)
    results = eco_dir / ("phase0.jsonl" if phase0 else "results.jsonl")
    rows = [json.loads(line) for line in results.read_text(encoding="utf-8").splitlines()] if results.is_file() else []
    done = {(r["repo"], r["number"]) for r in rows}
    selected = {}
    wanted = set()
    for entry in manifest["repositories"]:
        repo_dir = eco_dir / entry["repo"].replace("/", "__")
        prs = select_for_repo(github, entry, manifest, as_of, repo_dir)
        selected[entry["repo"]] = {"requested": entry["pr_count"], "selected": len(prs)}
        if len(prs) < entry["pr_count"]:
            log(f"{entry['repo']}: only {len(prs)} of {entry['pr_count']} PRs found in the sampling window")
        if phase0:
            prs = phase0_slice(prs, entry, manifest["phase0_smoke_prs_per_repo"])
        wanted.update((entry["repo"], pr["number"]) for pr in prs)
        for pr in prs:
            if (entry["repo"], pr["number"]) in done:
                continue
            row = score_pr(github, jar, cache, repo_dir, entry["repo"], pr, policy)
            rows.append(row)
            with results.open("a", encoding="utf-8") as handle:
                handle.write(json.dumps(row, sort_keys=True) + "\n")
            log(f"{entry['repo']}#{pr['number']}: {row['status']}")
    rows = [r for r in rows if (r["repo"], r["number"]) in wanted]
    summary = summarize(rows, manifest)
    summary["sample"] = selected
    (eco_dir / ("phase0-summary.json" if phase0 else "summary.json")).write_text(
        json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    (eco_dir / ("phase0-report.html" if phase0 else "report.html")).write_text(
        render_report_html(summary, rows, manifest, phase0), encoding="utf-8")
    return summary


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main(argv=None, github=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--validate-only", action="store_true")
    parser.add_argument("--jar", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--ecosystem", action="append", default=[])
    parser.add_argument("--phase0", action="store_true", help="score phase0_smoke_prs_per_repo PRs per repository")
    parser.add_argument("--as-of", type=dt.date.fromisoformat, default=dt.date.today())
    parser.add_argument("--policy", type=Path, help="directory copied to .aiv in each checkout")
    parser.add_argument("--cache", type=Path, help="clone cache (default: <output>/.cache)")
    args = parser.parse_args(argv)

    errors, index, manifests = validate(args.manifest)
    if errors:
        print("Benchmark manifest validation failed:")
        print("\n".join(f"  {e}" for e in errors))
        return 1
    holdout = sum(m["total_prs"] for m in manifests.values())
    print(f"Benchmark manifests OK: {len(manifests)} holdout ecosystems, {holdout} PRs")
    if args.validate_only:
        return 0
    if not args.jar or not args.output:
        parser.error("--jar and --output are required unless --validate-only is set")
    if not args.jar.is_file():
        parser.error(f"--jar {args.jar} does not exist")
    unknown = sorted(set(args.ecosystem) - set(manifests))
    if unknown:
        parser.error(f"unknown --ecosystem {unknown}; choose from {sorted(manifests)}")
    github = github or GitHub()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    (output / "run.json").write_text(json.dumps({
        "manifest": args.manifest.as_posix(), "manifest_sha256": sha256(args.manifest),
        "jar_sha256": sha256(args.jar), "as_of": args.as_of.isoformat(), "phase0": args.phase0,
        "policy": args.policy.as_posix() if args.policy else None,
    }, indent=2) + "\n", encoding="utf-8")
    failed = False
    for name in args.ecosystem or sorted(manifests):
        manifest = manifests[name]
        summary = run_ecosystem(github, manifest, args.jar.resolve(), output, (args.cache or output / ".cache"),
                                args.as_of, args.phase0, args.policy)
        print(f"{name}: {summary['prs']} PRs, status {summary['status']}, error rate {summary['error_rate']}")
        if args.phase0 and summary["prs"] == 0:
            print(f"{name}: phase 0 scored no PRs; check the sampling window and the selection.json files")
            failed = True
        elif args.phase0 and summary["error_rate"] > manifest["phase0_max_error_rate"]:
            print(f"{name}: phase 0 error rate {summary['error_rate']} exceeds {manifest['phase0_max_error_rate']}")
            failed = True
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
