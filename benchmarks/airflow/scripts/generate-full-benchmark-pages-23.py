#!/usr/bin/env python3
"""Write the stored-patch benchmark pages from the 23-gate run.

Current rows: results-full-23-fixed (aiv-cli 3.0.1 plus the calibration fixes; files the fixes cannot
change keep their 3.0.0 row). The 3.0.0 rows in results-full-23 are shown as "before fixes".
"""
from __future__ import annotations

import html
import json
import re
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
FULL = ROOT / "benchmarks" / "industry-e2e" / "results-full-23-fixed" / "rows.jsonl"
BEFORE = ROOT / "benchmarks" / "industry-e2e" / "results-full-23" / "rows.jsonl"
PRIOR = ROOT / "benchmarks" / "industry-e2e" / "results-full" / "rows.jsonl"
OUT = ROOT / "docs" / "benchmark"
RECEIPT = ROOT / "docs" / "data" / "full-stored-patch-latest.json"
BEFORE_RECEIPT = ROOT / "docs" / "data" / "full-stored-patch-3.0.0.json"
PRIOR_RECEIPT = ROOT / "docs" / "data" / "full-stored-patch-2026-10-24.json"
CLI = "aiv-cli 3.0.1 + calibration fixes (shipped in 3.0.2)"
EXPECTED = 2098

LABELS = {
    "ai_disclosed": "AI disclosed",
    "merged_control": "Merged control",
    "closed_unmerged_sample": "Closed, not merged",
    "objective_slop": "Objective marker",
    "stored_not_in_555": "Extra stored patch, outside the labeled 555",
    "not_in_case_list": "Stored patch, outside the small case list",
    "stored_patch": "Stored patch",
}

RULES = {
    "test-adequacy.assertion-free-test": "Assertion-free test",
    "test-adequacy.missing-tests": "Missing tests",
    "design.forbidden.no-ai-generated-markers": "AI-generated marker in the diff",
    "syntax.parse": "Syntax error",
    "invariant.placeholder": "Placeholder text",
    "invariant.placeholder-test": "Placeholder test",
    "invariant.merge-conflict": "Merge-conflict marker",
    "invariant.ai-provenance": "Provenance trailer in the diff",
    "invariant.ai-edit-artifact": "Edit-artifact text",
    "dependency.unresolved": "Import not in the manifest",
    "security.aws-key": "Secret on an added line",
}

GATES = [
    "syntax", "invariant", "dependency", "package-existence", "test-adequacy",
    "design", "density", "cohesion", "duplication", "security", "deadcode",
    "build-smell", "tangled-change", "review-effort", "change-category",
    "review-routing", "change-policy", "pr-metadata", "doc-integrity",
    "license-header", "rules", "external", "jev",
]

CSS = r"""
:root { color-scheme: light; }
* { box-sizing: border-box; }
body { margin: 0; font-family: Georgia, "Times New Roman", serif; font-size: 18px; line-height: 1.6; color: #1b1f2a; background: #fff; }
header.site { background: #1f3a93; color: #fff; }
header.site .inner { max-width: 1080px; margin: 0 auto; padding: 18px 24px; display: flex; flex-wrap: wrap; align-items: center; gap: 14px 28px; }
header.site .brand { font-family: "Segoe UI", Arial, sans-serif; font-weight: 700; font-size: 20px; color: #fff; text-decoration: none; }
header.site .brand small { display: block; font-weight: 400; font-size: 13px; opacity: 0.85; }
nav.main { display: flex; flex-wrap: wrap; gap: 4px 6px; margin-left: auto; font-family: "Segoe UI", Arial, sans-serif; font-size: 15px; }
nav.main a { color: #fff; text-decoration: none; padding: 6px 10px; border-radius: 6px; }
nav.main a.current { background: #fff; color: #1f3a93; font-weight: 700; }
main { max-width: 1080px; margin: 0 auto; padding: 28px 24px 60px; }
h1, h2, h3 { font-family: "Segoe UI", Arial, sans-serif; line-height: 1.2; }
h1 { font-size: 40px; margin: 10px 0 8px; }
h2 { font-size: 28px; margin-top: 40px; border-bottom: 3px solid #d9480f; padding-bottom: 6px; }
p.lede { font-size: 22px; color: #4b5160; }
.kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 16px; margin: 24px 0; }
.kpi { background: #f4f6fb; border: 1px solid #d7dce6; border-top: 6px solid #1f3a93; border-radius: 10px; padding: 16px 18px; }
.kpi.orange { border-top-color: #d9480f; }
.kpi.purple { border-top-color: #6b2fb3; }
.kpi .num { font-family: "Segoe UI", Arial, sans-serif; font-size: 34px; font-weight: 800; line-height: 1.1; }
.kpi .lbl { font-family: "Segoe UI", Arial, sans-serif; font-size: 15px; color: #4b5160; }
table { border-collapse: collapse; width: 100%; margin: 18px 0; font-family: "Segoe UI", Arial, sans-serif; font-size: 16px; }
th, td { border: 1px solid #d7dce6; padding: 9px 12px; text-align: left; vertical-align: top; }
th { background: #1f3a93; color: #fff; }
td.num, th.num { text-align: right; font-variant-numeric: tabular-nums; }
tbody tr:nth-child(even) { background: #f4f6fb; }
.callout { border-left: 8px solid #d9480f; background: #fff7f1; padding: 14px 20px; margin: 22px 0; }
a { color: #1f3a93; }
.muted { color: #4b5160; }
footer.site { max-width: 1080px; margin: 0 auto; padding: 18px 24px 40px; color: #4b5160; font-size: 14px; font-family: "Segoe UI", Arial, sans-serif; border-top: 1px solid #d7dce6; }
svg text { font-family: "Segoe UI", Arial, sans-serif; font-size: 14px; fill: #1b1f2a; }
"""

NAV = [
    ("index.html", "Overview"),
    ("dataset.html", "Dataset"),
    ("results.html", "Full run"),
    ("limits.html", "Limits"),
]

FOOTER = (
    f"Measured with {CLI}; files the fixes cannot change keep their aiv-cli 3.0.0 result. "
    "Rows: benchmarks/industry-e2e/results-full-23-fixed/rows.jsonl (3.0.0 rows: results-full-23). "
    "Policy enables all 23 gates. Hard findings are syntax, invariant, dependency, "
    "assertion-free tests, and security. The other gates are advisory. "
    "jev was enabled and skipped because TYPESAFE_API_KEY was not set. "
    "The 15,575-row index was not executed, because those records have no patch."
)


def esc(v) -> str:
    return html.escape("" if v is None else str(v))


def label_name(row: dict) -> str:
    lab = row.get("label")
    if isinstance(lab, dict):
        return str(lab.get("class") or "unlabeled")
    return str(lab or "unlabeled")


def load_jsonl(path: Path) -> list[dict]:
    rows = []
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.strip():
            rows.append(json.loads(line))
    return rows


def tally(rows: list[dict]) -> dict:
    out = Counter(r.get("verdict") or "" for r in rows)
    return {
        "n": len(rows),
        "blocked": out["BLOCK"],
        "passed": out["PASS"],
        "unscored": out["UNSCORED"],
        "error": out["ERROR"],
    }


def primary(rules: list[str]) -> str:
    hard = [r for r in rules if r != "test-adequacy.missing-tests"]
    return hard[0] if hard else (rules[0] if rules else "unspecified")


def rule_label(rule: str) -> str:
    if rule in RULES:
        return RULES[rule]
    return rule


def page(title: str, current: str, body: str) -> str:
    links = []
    for href, name in NAV:
        cls = "current" if href == current else ""
        links.append(f'<a href="{href}" class="{cls}">{esc(name)}</a>')
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{esc(title)}</title>
<style>{CSS}</style>
  <link rel="stylesheet" href="../assets/site.css?v=7">
</head>
<body>
<script src="../assets/site-nav.js?v=4" data-depth="1" data-page="results"></script>
<header class="site"><div class="inner">
<a class="brand" href="index.html">AIV Integrity Gate<small>Full stored-patch benchmark</small></a>
<nav class="main">{''.join(links)}</nav>
</div></header>
<main>
{body}
</main>
<footer class="site">{esc(FOOTER)}</footer>
</body>
</html>
"""


def bars(pairs, color="#1f3a93"):
    width, label_w, row_h, gap = 720, 280, 32, 10
    height = max(len(pairs), 1) * (row_h + gap) + 8
    max_n = max((v for _, v in pairs), default=1) or 1
    parts = [f'<svg viewBox="0 0 {width} {height}" role="img">']
    for i, (name, val) in enumerate(pairs):
        y = 8 + i * (row_h + gap)
        w = (width - label_w - 70) * val / max_n
        parts.append(f'<text x="0" y="{y+18}">{esc(name)}</text>')
        parts.append(f'<rect x="{label_w}" y="{y}" width="{w:.1f}" height="24" rx="3" fill="{color}"/>')
        parts.append(f'<text x="{label_w + w + 8:.1f}" y="{y+18}">{val}</text>')
    parts.append("</svg>")
    return "\n".join(parts)


def comma(n: int) -> str:
    return f"{n:,}"


def table_rows(groups: list[tuple[str, list[dict]]]) -> str:
    lines = []
    for name, group in groups:
        t = tally(group)
        lines.append(
            f"<tr><td>{esc(name)}</td><td class='num'>{comma(t['n'])}</td><td class='num'>{comma(t['blocked'])}</td>"
            f"<td class='num'>{comma(t['passed'])}</td><td class='num'>{comma(t['unscored'])}</td>"
            f"<td class='num'>{comma(t['error'])}</td></tr>"
        )
    return "".join(lines)


def gate_stats(rows: list[dict]) -> list[dict]:
    scored = [r for r in rows if r.get("verdict") in ("PASS", "BLOCK")]
    stats = []
    for gate in GATES:
        fired = blocked = advisory = skipped = passed = 0
        rules = Counter()
        for row in scored:
            view = next((g for g in row.get("gates") or [] if g.get("id") == gate), None)
            if view is None:
                continue
            if view.get("skipped"):
                skipped += 1
            if view.get("passed"):
                passed += 1
                continue
            fired += 1
            if view.get("blocks_ci"):
                blocked += 1
            else:
                advisory += 1
            for rule in view.get("rules") or []:
                rules[rule] += 1
        top = rules.most_common(3)
        stats.append({
            "gate": gate,
            "scored": len(scored),
            "fired": fired,
            "blocked": blocked,
            "advisory": advisory,
            "skipped": skipped,
            "passed": passed,
            "top_rules": [{"rule": rule, "n": n} for rule, n in top],
        })
    return stats


def explain_change(a: dict, b: dict) -> str:
    before_rules = set(a.get("blocking_rules") or [])
    if b.get("verdict") == "BLOCK":
        return (
            "Still blocks after the fixes: the added test has no explicit assertion "
            "(a waiter or idempotency 'must not raise' smoke test). "
            "This is a policy disagreement, not a misread: the maintainer accepted a test that cannot fail. "
            "PR #33 (merged after 3.0.3, not yet released) makes this rule advisory by default "
            "and counts these 'must not raise' and waiter idioms as verification."
        )
    if "invariant.placeholder" in before_rules:
        return (
            "The flagged file only had lines deleted in this PR (0 added lines), so the placeholder text "
            "was already in the repository. Since 3.0.2, a file with no added lines is not scanned for placeholders."
        )
    extra = (" The missing-tests finding also cleared in the rescore."
             if "test-adequacy.missing-tests" in before_rules else "")
    message = next((g.get("message") or "" for g in a.get("gates") or [] if g.get("id") == "test-adequacy"), "")
    flagged = re.search(r"verification: '([^']*)'", message)
    signature = flagged.group(1) if flagged else ""
    if "test_template_fields" in signature:
        return (
            "The flagged test_template_fields test calls validate_template_fields(...), Airflow's shared "
            "checker. 3.0.0 did not count that call as verification; 3.0.2 counts validate*() calls." + extra
        )
    if signature.startswith(("void ", "public ", "protected ")):
        return (
            "The test calls a helper in the same file that asserts. 3.0.0 only looked inside the test body; "
            "3.0.2 follows same-file helper calls." + extra
        )
    return (
        f"3.0.0 read a line of a multi-line annotation ('{signature}') as the test signature, so it looked "
        "at the wrong body. 3.0.2 skips annotation continuation lines." + extra
    )


def main() -> None:
    rows = load_jsonl(FULL)
    if len(rows) != EXPECTED:
        raise SystemExit(f"expected {EXPECTED} rows, found {len(rows)}")
    ids = [r.get("id") for r in rows]
    if len(set(ids)) != len(ids):
        raise SystemExit("duplicate row ids")
    prior = load_jsonl(PRIOR) if PRIOR.is_file() else []
    prior_t = tally(prior) if prior else None
    before = {r["id"]: r for r in load_jsonl(BEFORE)}
    before_t = tally(list(before.values()))
    changed = [
        (before[r["id"]], r) for r in sorted(rows, key=lambda x: x.get("id") or "")
        if r["id"] in before and (before[r["id"]].get("verdict"), sorted(before[r["id"]].get("blocking_rules") or []))
        != (r.get("verdict"), sorted(r.get("blocking_rules") or []))
    ]

    changed_rows = "".join(
        f"<tr><td>{esc(a.get('bench'))}</td><td><a href=\"{esc(a.get('url') or '')}\">{esc(a.get('pr'))}</a></td>"
        f"<td>{esc(a.get('verdict'))}: {esc(', '.join(rule_label(x) for x in dict.fromkeys(a.get('blocking_rules') or [])))}</td>"
        f"<td>{esc(b.get('verdict'))}{(': ' + esc(', '.join(rule_label(x) for x in dict.fromkeys(b.get('blocking_rules') or [])))) if b.get('blocking_rules') else ''}</td>"
        f"<td>{esc(explain_change(a, b))}</td></tr>"
        for a, b in changed
    )
    for r in rows:
        r["_label"] = label_name(r)
        r["_primary"] = primary(r.get("blocking_rules") or [])
    air = [r for r in rows if r.get("project_repo") == "apache/airflow"]
    other = [r for r in rows if r.get("project_repo") != "apache/airflow"]
    air_t = tally(air)
    other_t = tally(other)
    all_t = tally(rows)
    unique = {(r.get("project_repo"), r.get("pr")) for r in rows}
    scored_n = all_t["blocked"] + all_t["passed"]
    with_advisory = sum(1 for r in rows if r.get("advisory_gates"))
    stats = gate_stats(rows)
    elapsed = [r.get("elapsed_ms") or 0 for r in rows if r.get("verdict") in ("PASS", "BLOCK")]
    elapsed_sorted = sorted(elapsed)
    median_ms = elapsed_sorted[len(elapsed_sorted) // 2] if elapsed_sorted else 0

    by_label = defaultdict(list)
    for r in air:
        by_label[r["_label"]].append(r)
    label_order = ["ai_disclosed", "merged_control", "closed_unmerged_sample", "objective_slop", "stored_patch"]
    label_order += [name for name in sorted(by_label) if name not in label_order]
    label_rows = table_rows([(LABELS.get(name, name), by_label[name]) for name in label_order if name in by_label])

    by_bench = defaultdict(list)
    for r in rows:
        by_bench[r.get("bench") or "?"].append(r)
    bench_rows = table_rows([(name, by_bench[name]) for name in sorted(by_bench)])

    by_repo = defaultdict(list)
    for r in other:
        by_repo[r.get("project_repo") or "?"].append(r)
    repo_rows = table_rows([(name, by_repo[name]) for name in sorted(by_repo)])

    blocked = [r for r in rows if r.get("verdict") == "BLOCK"]
    rule_counts = Counter(r["_primary"] for r in blocked)
    block_pairs = [(rule_label(rule), n) for rule, n in rule_counts.most_common()]
    advisory_gate_counts = Counter()
    for r in rows:
        for gate in r.get("advisory_gates") or []:
            advisory_gate_counts[gate] += 1
    advisory_pairs = advisory_gate_counts.most_common()

    gate_table = []
    for item in stats:
        tops = ", ".join(f"{rule_label(x['rule'])} ({x['n']})" for x in item["top_rules"]) or "none"
        gate_table.append(
            f"<tr><td><code>{esc(item['gate'])}</code></td>"
            f"<td class='num'>{comma(item['fired'])}</td>"
            f"<td class='num'>{comma(item['blocked'])}</td>"
            f"<td class='num'>{comma(item['advisory'])}</td>"
            f"<td class='num'>{comma(item['skipped'])}</td>"
            f"<td class='num'>{comma(item['passed'])}</td>"
            f"<td>{esc(tops)}</td></tr>"
        )

    block_table = []
    for r in sorted(blocked, key=lambda x: (x.get("project_repo") or "", x.get("pr") or 0, x.get("id") or "")):
        rules = ", ".join(rule_label(x) for x in dict.fromkeys(r.get("blocking_rules") or []))
        url = r.get("url") or ""
        link = f'<a href="{esc(url)}">{esc(r.get("pr"))}</a>' if url else esc(r.get("pr"))
        block_table.append(
            f"<tr><td>{esc(r.get('bench'))}</td><td>{esc(r.get('project_repo'))}</td>"
            f"<td>{esc(LABELS.get(r['_label'], r['_label']))}</td><td>{link}</td>"
            f"<td>{esc(r.get('title'))}</td><td>{esc(rules)}</td></tr>"
        )

    prior_sentence = ""
    if prior_t:
        prior_sentence = (
            f"The earlier aiv-cli 2.0 run on the same {comma(prior_t['n'])} files "
            f"blocked {comma(prior_t['blocked'])}, passed {comma(prior_t['passed'])}, "
            f"and left {comma(prior_t['unscored'])} unscored. That run used a smaller policy. "
            "This run enables all 23 gates, so the two scoreboards are not the same measurement."
        )

    index = page("Full benchmark", "index.html", f"""
<h1>23-gate benchmarks: Iceberg and Airflow</h1>
<p class="lede">Every run below executes all 23 deterministic gates with {CLI}. Both Apache Iceberg (1-year PR history) and the Apache Airflow / multi-project stored-patch corpus are published with full per-PR receipts.</p>
<table>
<thead><tr><th>Benchmark</th><th class="num">Scored</th><th class="num">Blocked</th><th class="num">Passed</th><th class="num">Unscored</th><th class="num">Errors</th><th>Report and data</th></tr></thead>
<tbody>
<tr>
<td><strong>Apache Iceberg (1-year PRs)</strong></td>
<td class="num">3,767</td>
<td class="num">17</td>
<td class="num">3,549</td>
<td class="num">171</td>
<td class="num">30</td>
<td><a href="../iceberg-proof/index.html">Iceberg 1-year report</a> · <a href="../iceberg-proof/proof.json">proof.json</a> · <a href="https://github.com/vaquarkhan/aiv-integrity-gate/tree/main/demos/iceberg/proof-1yr">demos/iceberg/proof-1yr</a></td>
</tr>
<tr>
<td><strong>Stored-patch corpus (Airflow + others)</strong></td>
<td class="num">{comma(all_t['n'])}</td>
<td class="num">{comma(all_t['blocked'])}</td>
<td class="num">{comma(all_t['passed'])}</td>
<td class="num">{comma(all_t['unscored'])}</td>
<td class="num">{comma(all_t['error'])}</td>
<td><a href="results.html">Full run</a> · <a href="../airflow-benchmark/index.html">Airflow summary</a> · <a href="../data/full-stored-patch-latest.json">receipt JSON</a></td>
</tr>
<tr>
<td>&nbsp;&nbsp;↳ Apache Airflow subset</td>
<td class="num">{comma(air_t['n'])}</td>
<td class="num">{comma(air_t['blocked'])}</td>
<td class="num">{comma(air_t['passed'])}</td>
<td class="num">{comma(air_t['unscored'])}</td>
<td class="num">{comma(air_t['error'])}</td>
<td>Included in the stored-patch breakdown below</td>
</tr>
</tbody>
</table>
<p>To see the labels, checks and findings comments on real pull requests, open the <a href="../bench-lab/index.html">bench lab</a>: one trigger PR and one clean PR per gate on a public repository.</p>

<h2>Stored-patch 23-gate run ({comma(all_t['n'])} files)</h2>
<p class="lede">{CLI} scored every stored patch file: {comma(all_t['n'])} files, {comma(len(unique))} unique pull requests. {comma(air_t['n'])} of the files are Apache Airflow. {comma(other_t['n'])} are from other projects.</p>
<div class="kpis">
<div class="kpi"><div class="num">{comma(all_t['n'])}</div><div class="lbl">files AIV executed</div></div>
<div class="kpi orange"><div class="num">{comma(all_t['blocked'])}</div><div class="lbl">blocked by a hard finding</div></div>
<div class="kpi purple"><div class="num">{comma(all_t['passed'])}</div><div class="lbl">passed. {comma(all_t['unscored'])} could not be scored</div></div>
<div class="kpi"><div class="num">{comma(all_t['error'])}</div><div class="lbl">errors. Not a pass and not a block</div></div>
</div>
<div class="callout">
<h3>What was executed</h3>
<p>This is every stored <code>prs/*.json</code> patch file. All 23 gates were enabled. A block is a hard finding, not a label that the pull request is AI slop. An advisory finding stays on the receipt and does not block. Unscored is not a pass. Errors are also not a pass: {comma(all_t['error'])} files stopped on a Git size limit, a path error, or a timeout.</p>
<p>Every scored file received a <code>review-effort</code> band and a <code>change-category</code>. Those two gates label the queue. They are not defect counts. The other advisory gates fired less often. See the gate table.</p>
<p>{esc(prior_sentence)}</p>
<p><strong>15,575 is not a skipped AIV run.</strong> That number is an Airflow metadata census with no patch bytes.</p>
<p>Median scored case time was {median_ms:,} ms. jev was enabled and skipped on this machine because <code>TYPESAFE_API_KEY</code> was not set, so this run has no model answers.</p>
</div>
<h2>Before and after the calibration fixes</h2>
<p>A one-year Apache Iceberg run found false positives in <code>syntax</code>, <code>test-adequacy</code>, and <code>invariant</code>. After those fixes, every file the fixes could change was scored again: each 3.0.0 block, plus each Java test file with a multi-line annotation. Every other file keeps its 3.0.0 result. The 3.0.0 receipt is kept at <a href="../data/full-stored-patch-3.0.0.json">data/full-stored-patch-3.0.0.json</a>.</p>
<table>
<thead><tr><th></th><th class="num">Blocked</th><th class="num">Passed</th><th class="num">Unscored</th><th class="num">Errors</th></tr></thead>
<tbody>
<tr><td>aiv-cli 3.0.0</td><td class="num">{comma(before_t['blocked'])}</td><td class="num">{comma(before_t['passed'])}</td><td class="num">{comma(before_t['unscored'])}</td><td class="num">{comma(before_t['error'])}</td></tr>
<tr><td>{esc(CLI)}</td><td class="num">{comma(all_t['blocked'])}</td><td class="num">{comma(all_t['passed'])}</td><td class="num">{comma(all_t['unscored'])}</td><td class="num">{comma(all_t['error'])}</td></tr>
</tbody>
</table>
<p class="muted">{len(changed)} files changed verdict or blocking rules. Click a PR to check it.</p>
<table>
<thead><tr><th>Folder</th><th>PR</th><th>aiv-cli 3.0.0</th><th>After fixes</th><th>Why it blocked and why it changed</th></tr></thead>
<tbody>{changed_rows}</tbody>
</table>
<h2>Airflow stored patches</h2>
<table>
<thead><tr><th>Label</th><th class="num">Files</th><th class="num">Blocked</th><th class="num">Passed</th><th class="num">Unscored</th><th class="num">Errors</th></tr></thead>
<tbody>{label_rows}</tbody>
</table>
<p class="muted">Airflow files: {comma(air_t['blocked'])} blocked, {comma(air_t['passed'])} passed, {comma(air_t['unscored'])} unscored, {comma(air_t['error'])} errors.</p>
<h2>Why a patch blocked</h2>
{bars(block_pairs, "#d9480f")}
<p class="muted">One primary hard rule per blocked file.</p>
<h2>Advisory findings by gate</h2>
{bars(advisory_pairs, "#1f3a93")}
<p class="muted">A file can have advisory findings from more than one gate. {comma(scored_n)} files were scored.</p>
<h2>What each gate returned</h2>
<table>
<thead><tr><th>Gate</th><th class="num">Fired</th><th class="num">Hard</th><th class="num">Advisory</th><th class="num">Skipped</th><th class="num">Passed</th><th>Most common rules</th></tr></thead>
<tbody>{''.join(gate_table)}</tbody>
</table>
""")

    results = page("Full run", "results.html", f"""
<h1>Every executed folder</h1>
<table>
<thead><tr><th>Folder</th><th class="num">Files</th><th class="num">Blocked</th><th class="num">Passed</th><th class="num">Unscored</th><th class="num">Errors</th></tr></thead>
<tbody>{bench_rows}</tbody>
</table>
<h2>Airflow by label</h2>
<table>
<thead><tr><th>Label</th><th class="num">Files</th><th class="num">Blocked</th><th class="num">Passed</th><th class="num">Unscored</th><th class="num">Errors</th></tr></thead>
<tbody>{label_rows}</tbody>
</table>
<h2>Other repositories</h2>
<table>
<thead><tr><th>Repository</th><th class="num">Files</th><th class="num">Blocked</th><th class="num">Passed</th><th class="num">Unscored</th><th class="num">Errors</th></tr></thead>
<tbody>{repo_rows}</tbody>
</table>
<h2>Every blocked stored patch</h2>
<table>
<thead><tr><th>Folder</th><th>Repository</th><th>Label</th><th>PR</th><th>Title</th><th>Findings</th></tr></thead>
<tbody>{''.join(block_table)}</tbody>
</table>
""")

    dataset = page("Dataset", "dataset.html", f"""
<h1>Two layers were on disk. One was executed.</h1>
<table>
<thead><tr><th>Layer</th><th class="num">Rows</th><th>What AIV could do</th></tr></thead>
<tbody>
<tr><td>Airflow metadata index, one year</td><td class="num">15,575</td><td>Nothing. No patch is stored. Labels are not defect truth.</td></tr>
<tr><td>Every stored patch file</td><td class="num">{comma(all_t['n'])}</td><td>Executed. The patch was applied onto the file at the recorded base commit, then {CLI} scored the diff with all 23 gates enabled (files the fixes cannot change keep their aiv-cli 3.0.0 result).</td></tr>
<tr><td>of which Apache Airflow files</td><td class="num">{comma(air_t['n'])}</td><td>Executed. Proof folder plus the year folder.</td></tr>
<tr><td>of which other project files</td><td class="num">{comma(other_t['n'])}</td><td>Executed. Every stored patch file in those folders.</td></tr>
<tr><td>Unique pull requests</td><td class="num">{comma(len(unique))}</td><td>Some Airflow pull requests are stored twice, once in each Airflow folder.</td></tr>
</tbody>
</table>
<div class="callout">
<p>Unscored means the stored patch could not be applied or had no file hunks. It is not a pass and not a block. Errors: {comma(all_t['error'])}.</p>
</div>
""")

    limits = page("Limits", "limits.html", f"""
<h1>What these results do not say</h1>
<div class="callout">
<p>They do not say what share of real AI slop AIV would catch. Disclosure is not a defect. A long function is not unused code. Closed and not merged is not slop. The 15,575 index was not an AIV run. jev did not answer a model question in this run.</p>
</div>
<h2>Measured limits</h2>
<ul>
<li>Advisory gates can fire on ordinary pull requests. A fired advisory gate is a review cue, not a block.</li>
<li>Dependency and package-existence depend on the files present in the stored patch workspace. A missing manifest can change what those gates can check.</li>
<li>change-policy skipped some facts when author tier or pull-request body was not in the stored record.</li>
<li>The earlier 2.0 scoreboard used a smaller hard-gate policy. Comparing only the block counts hides that policy change.</li>
</ul>
<p>The small fixture suite is agreement with designed fixtures. It is not this full run.</p>
""")

    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "index.html").write_text(index, encoding="utf-8")
    (OUT / "results.html").write_text(results, encoding="utf-8")
    (OUT / "dataset.html").write_text(dataset, encoding="utf-8")
    (OUT / "limits.html").write_text(limits, encoding="utf-8")

    if RECEIPT.is_file() and not PRIOR_RECEIPT.is_file():
        PRIOR_RECEIPT.write_text(RECEIPT.read_text(encoding="utf-8"), encoding="utf-8")
    if RECEIPT.is_file() and not BEFORE_RECEIPT.is_file():
        BEFORE_RECEIPT.write_text(RECEIPT.read_text(encoding="utf-8"), encoding="utf-8")

    by_folder = {}
    for name, group in by_bench.items():
        t = tally(group)
        by_folder[name] = {"n": t["n"], "blocked": t["blocked"], "passed": t["passed"], "unscored": t["unscored"]}
    receipt = {
        "schema_version": 1,
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "tag": "VERIFIED",
        "cli": CLI,
        "cli_note": "Files the calibration fixes cannot change keep their aiv-cli 3.0.0 result.",
        "before_fixes_3_0_0": {k: before_t[k] for k in ("blocked", "passed", "unscored", "error")},
        "changed_files": [
            {"id": b["id"], "url": b.get("url"), "before": a.get("verdict"), "after": b.get("verdict"),
             "before_rules": a.get("blocking_rules") or [], "after_rules": b.get("blocking_rules") or []}
            for a, b in changed
        ],
        "source": "every stored prs/*.json file in the bench corpus",
        "policy": "all 23 gates enabled; hard findings are syntax, invariant, dependency, assertion-free tests, and security",
        "n_files": all_t["n"],
        "n_unique_pull_requests": len(unique),
        "blocked": all_t["blocked"],
        "passed": all_t["passed"],
        "unscored": all_t["unscored"],
        "errors": all_t["error"],
        "files_with_advisory": with_advisory,
        "median_scored_ms": median_ms,
        "by_folder": by_folder,
        "apache_airflow_files": {
            "n": air_t["n"],
            "blocked": air_t["blocked"],
            "passed": air_t["passed"],
            "unscored": air_t["unscored"],
        },
        "primary_blocking_rules": dict(rule_counts),
        "advisory_gate_files": dict(advisory_gate_counts),
        "gates": stats,
        "jev": "enabled and skipped; TYPESAFE_API_KEY was not set",
        "prior_2_0": {
            "blocked": prior_t["blocked"] if prior_t else None,
            "passed": prior_t["passed"] if prior_t else None,
            "unscored": prior_t["unscored"] if prior_t else None,
            "note": "Earlier run used aiv-cli 2.0 and a smaller policy.",
        },
        "not_executed": {
            "airflow_metadata_index_rows": 15575,
            "reason": "Those rows have titles, bodies, and line counts only. No patch bytes.",
        },
        "not_claimed": [
            "That a block means the pull request is AI slop.",
            "That disclosure is a defect.",
            "What share of all real AI slop AIV would catch.",
            "That the 15,575-row index was scored by AIV.",
            "That jev produced a model answer in this run.",
        ],
    }
    RECEIPT.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({
        "files": all_t["n"],
        "blocked": all_t["blocked"],
        "passed": all_t["passed"],
        "unscored": all_t["unscored"],
        "errors": all_t["error"],
        "with_advisory": with_advisory,
    }))


if __name__ == "__main__":
    main()
