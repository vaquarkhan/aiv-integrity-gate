"""Render docs/bench-lab/index.html from benchmarks/bench-lab/ci-results.json."""
from __future__ import annotations

import html
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = ROOT / "docs" / "bench-lab" / "index.html"
REPO = "https://github.com/vaquarkhan/aiv-airflow-bench"
HARD = ("syntax", "invariant", "dependency", "test-adequacy", "security")
NOT_LABELED = ("change-category",)

STYLE = """
:root { color-scheme: light; }
* { box-sizing: border-box; }
body { margin: 0; font-family: Georgia, "Times New Roman", serif; font-size: 18px; line-height: 1.6; color: #1b1f2a; background: #fff; }
header.site { background: #1f3a93; color: #fff; }
header.site .inner { max-width: 1180px; margin: 0 auto; padding: 18px 24px; }
header.site .brand { font-family: "Segoe UI", Arial, sans-serif; font-weight: 700; font-size: 20px; color: #fff; text-decoration: none; }
header.site .brand small { display: block; font-weight: 400; font-size: 13px; opacity: 0.85; }
main { max-width: 1180px; margin: 0 auto; padding: 28px 24px 60px; }
h1, h2, h3 { font-family: "Segoe UI", Arial, sans-serif; line-height: 1.2; }
h1 { font-size: 38px; margin: 10px 0 8px; }
h2 { font-size: 26px; margin-top: 40px; border-bottom: 3px solid #d9480f; padding-bottom: 6px; }
p.lede { font-size: 21px; color: #4b5160; }
table { border-collapse: collapse; width: 100%; margin: 18px 0; font-family: "Segoe UI", Arial, sans-serif; font-size: 14px; }
th, td { border: 1px solid #d7dce6; padding: 8px 10px; text-align: left; vertical-align: top; }
th { background: #1f3a93; color: #fff; }
tbody tr:nth-child(even) { background: #f4f6fb; }
.callout { border-left: 8px solid #1f3a93; background: #f4f6fb; padding: 14px 20px; margin: 22px 0; }
.kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 16px; margin: 24px 0; }
.kpi { background: #f4f6fb; border: 1px solid #d7dce6; border-top: 6px solid #1f3a93; border-radius: 10px; padding: 16px 18px; font-family: "Segoe UI", Arial, sans-serif; }
.kpi .num { font-size: 30px; font-weight: 800; line-height: 1.1; }
.kpi .lbl { font-size: 14px; color: #4b5160; }
code { font-family: Consolas, "Courier New", monospace; font-size: 13px; background: #eef1f7; padding: 1px 5px; border-radius: 4px; }
a { color: #1f3a93; }
.tag { display: inline-block; font-size: 12px; font-weight: 700; padding: 1px 7px; border-radius: 4px; margin: 1px 2px 1px 0; background: #e8eefc; color: #1f3a93; }
.tag.findings { background: #fde2e1; color: #b42318; }
.tag.advisory { background: #fff4d6; color: #92400e; }
.block { color: #b42318; font-weight: 700; }
.pass { color: #047857; font-weight: 700; }
.infra { color: #6b7280; font-weight: 700; }
footer.site { max-width: 1180px; margin: 0 auto; padding: 18px 24px 40px; color: #4b5160; font-size: 14px; font-family: "Segoe UI", Arial, sans-serif; border-top: 1px solid #d7dce6; }
"""


def esc(s: str) -> str:
    return html.escape(s, quote=True)


def labels_html(labels: list[str]) -> str:
    out = []
    for lab in labels:
        cls = "findings" if lab == "aiv:slop-signals" else "advisory" if lab == "aiv:advisory" else ""
        out.append(f'<span class="tag {cls}">{esc(lab)}</span>')
    return "".join(out) or "none"


def verdict_html(row: dict) -> str:
    if "blocking" not in row:
        return '<span class="infra">not run</span>'
    if row["blocking"] and row.get("check") == "SUCCESS":
        return '<span class="block">blocked in the report</span>, <span class="pass">check green</span> (shadow mode)'
    return '<span class="block">blocked</span>' if row["blocking"] else '<span class="pass">passed</span>'


def gate_rules(row: dict, gate: str | None) -> str:
    rules = row.get("rules") or []
    if gate:
        rules = [r for r in rules if r == gate or r.startswith(gate + ".")]
    else:
        rules = [r for r in rules if not r.startswith(("review-effort.", "change-category.", "review-routing."))]
    return ", ".join(f"<code>{esc(r)}</code>" for r in rules) or "none"


def cell(row: dict | None, gate: str | None) -> str:
    if row is None:
        return "<td>not run</td>"
    return (f'<td><a href="{esc(row["url"])}">#{row["number"]}</a> {verdict_html(row)}<br>'
            f'{labels_html(row["labels"])}<br>{gate_rules(row, gate)}</td>')


SLOP_GATES = ("ai-slop", "ai-good")


def copilot_cell(row: dict) -> str:
    cp = row.get("copilot") or {}
    if not cp.get("reviewed"):
        return "<td>no review</td>"
    comments = cp.get("comments") or []
    first = comments[0]["body"].strip().splitlines()[0][:220] if comments else ""
    text = f"reviewed, {len(comments)} inline comment(s)"
    if first:
        text += f"<br><em>{esc(first)}</em>"
    return f"<td>{text}</td>"


def slop_section(rows: list[dict]) -> str:
    if not rows:
        return ""
    slop = [r for r in rows if r["gate"] == "ai-slop"]
    good = [r for r in rows if r["gate"] == "ai-good"]
    blocked = sum(1 for r in slop if r.get("blocking"))
    flagged = sum(1 for r in slop if not r.get("blocking") and "aiv:advisory" in r["labels"])
    reviewed = sum(1 for r in rows if (r.get("copilot") or {}).get("reviewed"))
    commented = sum(1 for r in slop if (r.get("copilot") or {}).get("comments"))
    body = []
    for r in slop + good:
        kind = "AI slop" if r["gate"] == "ai-slop" else "Good PR"
        body.append(f'<tr><td><a href="{esc(r["url"])}">#{r["number"]}</a> {esc(r["title"])}<br><small>{kind}</small></td>'
                    f'<td>{esc(r.get("note") or "well-described change with real assertions")}</td>'
                    f'{cell(r, None)}{copilot_cell(r)}</tr>')
    copilot_note = (f"Copilot reviewed {reviewed} of {len(rows)} PRs and left inline comments on {commented} of "
                    f"{len(slop)} slop PRs." if reviewed else
                    "The bench workflow requests Copilot code review on every PR, but no review has been posted. "
                    "The PRs are opened from an account without Copilot code review access (GitHub's Free plan "
                    "does not include pull request review), so GitHub skips the request. The column fills in "
                    "automatically once a Copilot-licensed author opens the PRs.")
    return f"""
<h2 id="ai-slop">AI slop round: AIV next to Copilot code review</h2>
<p>{len(slop)} PRs in the shapes reviewers complain about, and {len(good)} well-prepared PRs. Two slop PRs are
deliberately outside AIV's scope (a test that compares a value with itself, and a logic bug) to show where a
model-based reviewer is the right tool.</p>
<div class="kpis">
<div class="kpi"><div class="num">{blocked} of {len(slop)}</div><div class="lbl">Slop PRs blocked by a hard AIV finding</div></div>
<div class="kpi"><div class="num">{flagged} of {len(slop)}</div><div class="lbl">Slop PRs left passing but labeled <code>aiv:advisory</code></div></div>
<div class="kpi"><div class="num">{sum(1 for r in good if r.get("blocking"))} of {len(good)}</div><div class="lbl">Good PRs blocked</div></div>
</div>
<p>{copilot_note}</p>
<table>
<thead><tr><th>Pull request</th><th>What is wrong</th><th>AIV result</th><th>Copilot code review</th></tr></thead>
<tbody>
{chr(10).join(body)}
</tbody>
</table>
"""


def expected_text(r: dict) -> str:
    text = "blocked" if r["expected"]["verdict"] == "block" else "passed"
    rules = [x for x in r["expected"]["rules"] if "." in x]
    if rules:
        text += ", reports " + ", ".join(f"<code>{esc(x)}</code>" for x in rules)
    quiet = [x for x in r["expected"].get("absent", []) if "." in x]
    if quiet:
        text += ", no " + ", ".join(f"<code>{esc(x)}</code>" for x in quiet)
    if is_calibration(r) and r["id"].startswith("shadow-"):
        text += "; the check stays green"
    return text


def is_calibration(r: dict) -> bool:
    return r["id"].startswith(("calib-", "shadow-"))


def regression_section(rows: list[dict], anchor: str, title: str, intro: str) -> str:
    if not rows:
        return ""
    matched = sum(1 for r in rows if "blocking" in r and not r.get("problems"))
    body = []
    for r in rows:
        body.append(f'<tr><td><a href="{esc(r["url"])}">#{r["number"]}</a> {esc(r["title"])}</td>'
                    f'<td>{esc(r.get("note") or "")}</td><td>{expected_text(r)}</td>{cell(r, None)}</tr>')
    return f"""
<h2 id="{anchor}">{title}</h2>
<p>{intro} {matched} of {len(rows)} matched every expectation.</p>
<table>
<thead><tr><th>Pull request</th><th>What it checks</th><th>Expected</th><th>AIV result</th></tr></thead>
<tbody>
{chr(10).join(body)}
</tbody>
</table>
"""


def main():
    all_rows = json.loads((HERE / "ci-results.json").read_text(encoding="utf-8"))
    calibration_rows = [r for r in all_rows if is_calibration(r)]
    all_rows = [r for r in all_rows if not is_calibration(r)]
    rows = [r for r in all_rows if r["gate"] not in SLOP_GATES + ("regression", "weakening")]
    slop_rows = [r for r in all_rows if r["gate"] in SLOP_GATES]
    regression_rows = [r for r in all_rows if r["gate"] == "regression"]
    weakening_rows = [r for r in all_rows if r["gate"] == "weakening"]
    by_id = {r["id"]: r for r in rows}
    ran = [r for r in rows if "blocking" in r]
    gates = []
    for r in rows:
        if r["gate"] not in gates and r["gate"] != "combined":
            gates.append(r["gate"])

    expected_blocks = [r for r in rows if r["expected"]["verdict"] == "block"]
    blocked_ok = sum(1 for r in expected_blocks if r.get("blocking"))
    clean = [r for r in rows if r["kind"] == "clean"]
    clean_blocked = sum(1 for r in clean if r.get("blocking"))
    adv_triggers = [r for r in rows if r["kind"] == "trigger" and r["gate"] not in HARD + NOT_LABELED
                    and r["gate"] != "combined"]
    adv_labeled = sum(1 for r in adv_triggers if "aiv:advisory" in r["labels"])
    adv_ran = sum(1 for r in adv_triggers if "blocking" in r)
    matched = sum(1 for r in ran if not r.get("problems"))

    table = []
    for g in gates:
        mode = "hard" if g in HARD else "advisory"
        table.append(f"<tr><td><code>{esc(g)}</code></td><td>{mode}</td>"
                     f"{cell(by_id.get(g + '-trigger'), g)}{cell(by_id.get(g + '-clean'), g)}</tr>")
    combos = []
    for sid, name in (("slop-combo-trigger", "Low-effort PR with several defects"),
                      ("good-combo-clean", "Well-described, tested PR")):
        r = by_id.get(sid)
        if r:
            combos.append(f"<tr><td>{name}</td><td>{esc(r['title'])}</td>{cell(r, None)}</tr>")

    not_run = [r for r in rows if "blocking" not in r]
    not_run_note = ""
    if not_run:
        links = ", ".join(f'<a href="{esc(r["url"])}">#{r["number"]}</a>' for r in not_run)
        not_run_note = (f"<li>{len(not_run)} PR(s) did not reach AIV because the CLI build could not download "
                        f"from Maven Central (HTTP 429): {links}. They are shown as not run.</li>")

    page = f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>AIV bench lab: one trigger and one clean PR per gate</title>
<style>{STYLE}</style>
<link rel="stylesheet" href="../assets/site.css?v=7">
</head>
<body>
<script src="../assets/site-nav.js?v=5" data-depth="1" data-page="results"></script>
<header class="site"><div class="inner">
<a class="brand" href="../index.html">AIV Integrity Gate<small>Bench lab on a live GitHub repository</small></a>
</div></header>
<main>
<h1>Bench lab: one trigger and one clean PR per gate</h1>
<p class="lede">We opened {len(rows)} real pull requests on <a href="{REPO}">vaquarkhan/aiv-airflow-bench</a>, a public repository with Airflow DAG code and Iceberg-style Java. Each gate gets a trigger PR that contains the defect and a clean PR with the same intent and the defect fixed. Two combined PRs show a low-effort change and a well-prepared one. AIV ran in GitHub Actions on every PR, set the check result, applied labels, and posted findings.</p>

<div class="callout">
<p><strong>Live demo.</strong> Open <a href="{REPO}/pulls">the pull requests on vaquarkhan/aiv-airflow-bench</a> and click any PR. Each one shows the <code>aiv</code> check, the labels, a findings comment, and an "AIV: all 23 gates" comment with every gate's result. Good places to start: <a href="{REPO}/pull/139">#139</a> (partial AI paste, blocked), <a href="{REPO}/pull/146">#146</a> (vague DAG PR, advisory), and <a href="{REPO}/pull/149">#149</a> (good PR, passed). Filter by label: <a href="{REPO}/pulls?q=is%3Apr+label%3Aaiv%3Aslop-signals">aiv:slop-signals</a> · <a href="{REPO}/pulls?q=is%3Apr+label%3Aaiv%3Aadvisory">aiv:advisory</a>.</p>
</div>

<div class="kpis">
<div class="kpi"><div class="num">{blocked_ok} of {len(expected_blocks)}</div><div class="lbl">Hard-defect PRs blocked (syntax, invariant, dependency, test-adequacy, security, low-effort combo)</div></div>
<div class="kpi"><div class="num">{clean_blocked} of {len(clean)}</div><div class="lbl">Clean PRs blocked</div></div>
<div class="kpi"><div class="num">{adv_labeled} of {adv_ran}</div><div class="lbl">Advisory trigger PRs labeled <code>aiv:advisory</code> and left passing</div></div>
<div class="kpi"><div class="num">{matched} of {len(ran)}</div><div class="lbl">PRs where AIV ran and every expected verdict and rule matched</div></div>
</div>

<div class="callout">
<p><strong>How to read the labels.</strong> <span class="tag findings">aiv:slop-signals</span> means a hard gate found an objective defect and the check failed. <span class="tag advisory">aiv:advisory</span> means an advisory gate found something a reviewer should look at; the check still passes. <span class="tag">aiv:review-lite</span> and <span class="tag">aiv:review-balanced</span> are the routing tier, based on size and risk. Labels describe evidence in the diff. They do not say who or what wrote the change.</p>
</div>

{slop_section(slop_rows)}
<h2>Per-gate results</h2>
<p>Each cell links to the pull request and shows the verdict, the labels AIV applied, and the rules this gate reported.</p>
<table>
<thead><tr><th>Gate</th><th>Mode</th><th>Trigger PR (defect present)</th><th>Clean PR (defect fixed)</th></tr></thead>
<tbody>
{chr(10).join(table)}
</tbody>
</table>

<h2>Combined PRs</h2>
<table>
<thead><tr><th>Scenario</th><th>Title</th><th>Result and non-routing rules</th></tr></thead>
<tbody>
{chr(10).join(combos)}
</tbody>
</table>
{regression_section(weakening_rows, "weakening", "Weakened tests and CI",
                    "A suite can be made green without fixing anything: delete a failing test, disable it, drop its "
                    "assertion, or tell CI to ignore the failure. Six PRs do that, and three make legitimate edits "
                    "to the same files that must stay quiet. <code>test-adequacy.weakened-test</code> appears in the "
                    "PR comment; this bench's <code>advisory_label_gates</code> does not list "
                    "<code>test-adequacy</code>, so those PRs get no <code>aiv:advisory</code> label. "
                    "<code>build-smell.ci-weakened</code> does label. #163 is labeled because ruff flagged import "
                    "order (<code>I001</code>) in the scenario file, not because of the new rule.")}
{regression_section(calibration_rows, "calibration", "Calibration round: 3.0.2 defaults",
                    "Fixes from the Apache Iceberg 1-year review. A production file whose diff only changes "
                    "comments needs no test; the same file with a code change and no test is still flagged. "
                    "Branches named <code>lab/shadow-*</code> run the Action with <code>mode: shadow</code>: "
                    "findings are commented and labeled, and the check stays green even when a hard gate "
                    "blocks. The bot-author exemption for <code>pr-metadata</code> is checked locally only, "
                    "because these PRs are opened by a person.")}
{regression_section(regression_rows, "regression", "Regression checks for recent fixes",
                    "The bench workflow built AIV from source before the 3.0.2 release, so these PRs exercised fixes before they "
                    "are released. Each one reproduces a false positive or false negative found while scoring real "
                    "Apache Iceberg and Airflow pull requests.")}
<h2>Notes</h2>
<ul>
<li><code>jev</code> is not in this lab because it needs a model API key. The other 22 gates ran as configured in <a href="{REPO}/blob/main/.aiv/config.yaml">.aiv/config.yaml</a>.</li>
<li><code>change-category</code> reports a finding on every PR but is not in the label list, so its trigger PR has no extra label by design.</li>
<li>The <code>change-policy</code> clean PR also received <code>aiv:advisory</code> because the runner's ruff flagged import sorting (<code>I001</code>) on a long import line in the scenario. That finding is correct; the scenario, not the gate, caused it.</li>
{not_run_note}
<li>Scenario source and expectations: <code>benchmarks/bench-lab/scenarios.py</code>. Raw results: <code>benchmarks/bench-lab/ci-results.json</code>.</li>
</ul>

<p><strong>More evidence:</strong> <a href="../benchmark/index.html">23-gate benchmarks (Iceberg and Airflow)</a> · <a href="../oss-discussions/index.html">OSS discussions mapped to AIV</a> · <a href="../gates/index.html">Gate reference</a></p>
</main>
<footer class="site">AIV Integrity Gate · Bench lab results are generated from GitHub Actions runs on public pull requests.</footer>
</body>
</html>
"""
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(page, encoding="utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
