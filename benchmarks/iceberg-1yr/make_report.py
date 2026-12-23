#!/usr/bin/env python3
"""Build the PMC-ready proof report from results/rows.jsonl + index.json.

Defaults to the Iceberg 1-year run in this folder. Set AIV_BENCH_DIR, AIV_BENCH_REPO, AIV_BENCH_PROJECT,
AIV_BENCH_PERIOD and AIV_BENCH_PAGES_SLUG to build the same report for another repository.

Outputs (under <bench dir>/results/): report.md, report.html, proof.json, per_pr_verdicts.csv, calibration.json
"""
from __future__ import annotations

import csv
import html
import io
import json
import os
import re
import statistics
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path

HERE = Path(os.environ.get("AIV_BENCH_DIR") or Path(__file__).resolve().parent).resolve()
REPO = os.environ.get("AIV_BENCH_REPO", "apache/iceberg")
PROJECT = os.environ.get("AIV_BENCH_PROJECT", "Apache Iceberg")
PERIOD = os.environ.get("AIV_BENCH_PERIOD", "1-Year")
PAGES_URL = "https://vaquarkhan.github.io/aiv-integrity-gate/" + os.environ.get("AIV_BENCH_PAGES_SLUG", "iceberg-proof") + "/"
REPORT_TITLE = f"AIV Integrity Gate: {PROJECT} {PERIOD} Proof Report"
ROWS = HERE / "results" / "rows.jsonl"
# Rows rescored after a fix replace the matching PR in rows.jsonl. Kept separate because AIV refuses
# changed files over 2 MiB, and rows.jsonl is larger than that.
RESCORED_ROWS = HERE / "results" / "rows-rescored.jsonl"
INDEX = HERE / "index.json"
REPORT_MD = HERE / "results" / "report.md"
REPORT_HTML = HERE / "results" / "report.html"
PROOF_JSON = HERE / "results" / "proof.json"
PER_PR_CSV = HERE / "results" / "per_pr_verdicts.csv"
PRE_FIX_ROWS = HERE / "results" / "rows.jsonl.pre-fix.bak"
CALIBRATION_JSON = HERE / "results" / "calibration.json"
CLI_LABEL = os.environ.get("AIV_BENCH_CLI_LABEL") or "aiv-cli 3.0.1 + calibration fixes from this run (shipped in 3.0.2)"
# AIV refuses changed files over 2 MiB, so a larger CSV is published as numbered parts.
CSV_PART_LIMIT = 1_900_000
CALIBRATION_FIXES = [
    ("syntax", "YAML with application tags (mkdocs <code>!ENV</code>, <code>!!python/name:</code>) reported as unparseable",
     "Compose YAML without constructing objects; any tag is accepted", "17398"),
    ("test-adequacy", "Test delegates its assertions to a helper in the same file",
     "Follow same-file helper calls (fixed point) before flagging", "15818"),
    ("test-adequacy", "Test calls an inherited <code>validate*</code> helper (<code>writeAndValidate</code>, <code>validateTaskScanResiduals</code>)",
     "Count <code>validate*(</code> calls as verification", "19464"),
    ("test-adequacy", "Multi-line annotation such as <code>@EnumSource(</code> read as the test signature",
     "Skip annotation continuation lines by parenthesis depth", "19266"),
    ("test-adequacy", "<code>@Disabled</code> / <code>@Ignore</code> empty override flagged",
     "Skip disabled tests", "19039"),
    ("invariant", "Deletion-only change scanned pre-existing text (a masked email address in a docstring)",
     "A file in the diff with no added lines has no added surface", "18841"),
    ("bench harness", "GitHub REST <code>patch</code> renders Java <code>\\u0000</code> as <code>\\^@</code>, so applied files did not parse",
     "Map caret notation back to <code>\\uXXXX</code> before applying the patch", "18604"),
    ("doc-integrity", "A Markdown link that is not a valid Windows path (<code>\\\\Footnotes</code>, <code>[https://...</code>) stopped the run with exit code 2",
     "Skip text that cannot be a file path; 8 PRs rescored", "19221"),
]
if (HERE / "calibration_fixes.json").is_file():
    CALIBRATION_FIXES = [tuple(x) for x in json.loads((HERE / "calibration_fixes.json").read_text(encoding="utf-8"))]
elif REPO != "apache/iceberg":
    CALIBRATION_FIXES = []

SOFT_IN_HARD_GATE = {
    "test-adequacy.missing-tests", "test-adequacy.unreferenced-change", "test-adequacy.uncovered-change",
}
INTENT = {
    "policy.template-compliance", "policy.small-intent-large-diff", "policy.small-fix-huge-diff",
    "policy.missing-verification-note",
}
TESTS = {
    "test-adequacy.missing-tests", "test-adequacy.unreferenced-change", "test-adequacy.uncovered-change",
    "policy.untested-source-change",
}
ISSUE = {"policy.external-unlinked-source-change"}
SMELL_GATES = {"density", "deadcode", "duplication", "pr-metadata"}
SCOPE_GATES = {"tangled-change", "cohesion"}
EXTERNAL = {"CONTRIBUTOR", "FIRST_TIME_CONTRIBUTOR", "FIRST_TIMER", "NONE"}
BOT_RE = re.compile(r"(\[bot\]$|^dependabot|^renovate|^github-actions|^asfgit)", re.I)
DISCLOSURE_RE = re.compile(r"(generated-by:|ai\s+disclosure|ai-assisted|co-authored-by:.*(claude|codex|cursor|copilot|gemini))", re.I)

RULE_EXPLAIN = {
    "test-adequacy.assertion-free-test": "Added test has no assertion",
    "test-adequacy.missing-tests": "Production code changed without tests",
    "test-adequacy.unreferenced-change": "Changed prod symbol not mentioned in tests",
    "test-adequacy.uncovered-change": "Changed code not covered by tests",
    "policy.untested-source-change": "Source change without matching tests",
    "policy.missing-verification-note": "Missing 'how was this tested' verification note",
    "policy.external-unlinked-source-change": "External 200+ line source change with no linked issue",
    "policy.template-compliance": "Missing required PR template sections",
    "policy.small-intent-large-diff": "Short PR description for a large diff",
    "policy.small-fix-huge-diff": "Title claims small fix but diff is huge",
    "syntax.parse": "Syntax/parse error in changed source file",
    "invariant": "Merge marker, SEARCH/REPLACE paste, elision, or placeholder",
    "dependency": "Unresolved/hallucinated import not in manifest",
    "security": "Potential secret or credential in diff",
    "tangled-change": "PR mixes multiple unrelated concerns",
    "cohesion": "PR touches too many unrelated modules",
    "density.ldr": "Thin/low-signal boilerplate code",
    "deadcode": "Commented-out dead code left in diff",
    "duplication": "Duplicated code block copied from existing source",
    "pr-metadata.title-prefix": "Weak or malformed PR title",
}


def explain_rule(rule: str) -> str:
    if rule in RULE_EXPLAIN:
        return RULE_EXPLAIN[rule]
    prefix = rule.split(".", 1)[0]
    if prefix in RULE_EXPLAIN:
        return f"{RULE_EXPLAIN[prefix]} ({rule})"
    return rule


def split_rules(row: dict) -> dict:
    hard = [r for r in row.get("blocking_rules") or [] if r not in SOFT_IN_HARD_GATE]
    moved = [r for r in row.get("blocking_rules") or [] if r in SOFT_IN_HARD_GATE]
    row["blocking_rules"] = hard
    row["advisory_rules"] = sorted(set((row.get("advisory_rules") or []) + moved))
    return row


def is_bot(author: str) -> bool:
    return bool(BOT_RE.search(author or ""))


NEGATED_DISCLOSURE_RE = re.compile(r"ai\s+disclosure\W{0,6}(none|n/?a\b|no\b|not used|did not use|didn.t use)", re.I)


def has_disclosure(body: str) -> bool:
    body = body or ""
    return bool(DISCLOSURE_RE.search(body)) and not NEGATED_DISCLOSURE_RE.search(body)


def hours_between(start: str | None, end: str | None) -> float | None:
    if not start or not end:
        return None
    try:
        t0 = datetime.fromisoformat(start.replace("Z", "+00:00"))
        t1 = datetime.fromisoformat(end.replace("Z", "+00:00"))
        return max(0.0, (t1 - t0).total_seconds() / 3600.0)
    except Exception:
        return None


def readiness(row: dict) -> list[str]:
    rules = set(row.get("blocking_rules") or []) | set(row.get("advisory_rules") or [])
    labels = []
    if row.get("status") == "blocked":
        labels.append("aiv:needs-fix")
    if rules & INTENT or any(r.startswith("pr-metadata") for r in rules):
        labels.append("aiv:needs-intent")
    if rules & TESTS:
        labels.append("aiv:needs-tests")
    if rules & ISSUE:
        labels.append("aiv:needs-issue")
    return labels or ["aiv:review-ready"]


def effort_band(row: dict) -> str:
    for rule in row.get("advisory_rules") or []:
        if rule.startswith("review-effort."):
            return rule.split(".", 1)[1]
    return "none"


def aiv_labels(row: dict) -> list[str]:
    """Labels `aiv triage readiness` emits for this report (TriageReadinessCommand.java)."""
    if row["status"] not in ("blocked", "passed"):
        return []
    return list(readiness(row))


def waterfall_bucket(row: dict, meta: dict) -> str:
    if is_bot(row.get("author", "")):
        return "1. Automated bot"
    if row["status"] in ("unscored", "error"):
        return "7. Unscored / error"
    if row["status"] == "blocked":
        return "2. Hard block (objective defect)"
    adv_gates = set(row.get("advisory_gates") or [])
    adv_rules = set(row.get("advisory_rules") or [])
    smell_hits = len(adv_gates & SMELL_GATES) + (1 if (adv_rules & TESTS) else 0)
    if smell_hits >= 2:
        return "3. Multi-smell advisory (>=2)"
    if (adv_gates & SCOPE_GATES) or effort_band(row) == "high-effort":
        return "4. Tangled / high-effort scope"
    if has_disclosure(meta.get("body", "")):
        return "5. Clean (self-declared AI use)"
    return "6. Clean standard / fast-track"


GATES_23 = [
    "syntax", "invariant", "dependency", "package-existence", "test-adequacy", "design", "density",
    "cohesion", "duplication", "security", "deadcode", "build-smell", "tangled-change", "review-effort",
    "change-category", "review-routing", "change-policy", "pr-metadata", "doc-integrity", "license-header",
    "rules", "external", "jev",
]
C_MERGED, C_CLOSED, C_OPEN = "#d2a8ff", "#ff7b72", "#56d364"
C_BLOCK, C_ADV, C_SKIP, C_PASS, C_GREY = "#f85149", "#e3b341", "#6e7681", "#3fb950", "#8b949e"


def pr_links(rs: list[dict]) -> str:
    return ", ".join(
        f'<a href="{html.escape(r.get("html_url", ""))}" target="_blank">#{r["number"]}</a>' for r in rs
    )


def svg_hbars(items: list[tuple[str, list[tuple[float, str, str]]]], width: int = 900, label_w: int = 230,
              bar_h: int = 20, gap: int = 7, unit: str = "", max_val: float | None = None,
              title: str = "Bar chart") -> str:
    """Horizontal (optionally stacked) bars. items = [(label, [(value, color, tooltip), ...]), ...]."""
    if not items:
        return "<p class='muted'>No data yet.</p>"
    totals = [sum(v for v, _, _ in segs) for _, segs in items]
    top = max_val if max_val else (max(totals) or 1)
    plot_w = width - label_w - 70
    h = len(items) * (bar_h + gap) + 10
    esc_title = html.escape(title)
    out = [f'<svg viewBox="0 0 {width} {h}" width="100%" role="img" aria-label="{esc_title}" style="max-width:{width}px"><title>{esc_title}</title>']
    for i, (label, segs) in enumerate(items):
        y = 5 + i * (bar_h + gap)
        out.append(f'<text x="{label_w - 8}" y="{y + bar_h * 0.72}" text-anchor="end" fill="#c9d1d9" font-size="12">{html.escape(label)}</text>')
        out.append(f'<rect x="{label_w}" y="{y}" width="{plot_w}" height="{bar_h}" fill="#161b22" rx="3"/>')
        x = float(label_w)
        for v, color, tip in segs:
            w = plot_w * (v / top) if top else 0
            if w > 0:
                out.append(f'<rect x="{x:.1f}" y="{y}" width="{w:.1f}" height="{bar_h}" fill="{color}" rx="2"><title>{html.escape(tip)}</title></rect>')
            x += w
        total = totals[i]
        shown = f"{total:.1f}{unit}" if unit else f"{int(total):,}"
        out.append(f'<text x="{x + 6:.1f}" y="{y + bar_h * 0.72}" fill="#8b949e" font-size="11">{shown}</text>')
    out.append("</svg>")
    return "".join(out)


def svg_grouped(categories: list[str], series: list[tuple[str, str, list[float]]], width: int = 900,
                height: int = 300, unit: str = "%", title: str = "Grouped bar chart") -> str:
    """Vertical grouped bars. series = [(name, color, values-per-category), ...]."""
    if not categories:
        return "<p class='muted'>No data yet.</p>"
    pad_l, pad_b, pad_t = 44, 54, 14
    plot_w, plot_h = width - pad_l - 10, height - pad_b - pad_t
    top = max([v for _, _, vals in series for v in vals] + [1])
    top = 100.0 if unit == "%" and top > 60 else top * 1.15
    group_w = plot_w / len(categories)
    bar_w = min(26.0, (group_w - 12) / max(1, len(series)))
    esc_title = html.escape(title)
    out = [f'<svg viewBox="0 0 {width} {height}" width="100%" role="img" aria-label="{esc_title}" style="max-width:{width}px"><title>{esc_title}</title>']
    for k in range(5):
        gv = top * k / 4
        gy = pad_t + plot_h - plot_h * k / 4
        out.append(f'<line x1="{pad_l}" x2="{width - 10}" y1="{gy:.1f}" y2="{gy:.1f}" stroke="#21262d"/>')
        out.append(f'<text x="{pad_l - 6}" y="{gy + 4:.1f}" text-anchor="end" fill="#8b949e" font-size="10">{gv:.0f}{unit}</text>')
    for ci, cat in enumerate(categories):
        gx = pad_l + ci * group_w + (group_w - bar_w * len(series)) / 2
        for si, (name, color, vals) in enumerate(series):
            v = vals[ci]
            bh = plot_h * (v / top) if top else 0
            x = gx + si * bar_w
            y = pad_t + plot_h - bh
            out.append(f'<rect x="{x:.1f}" y="{y:.1f}" width="{bar_w - 2:.1f}" height="{bh:.1f}" fill="{color}" rx="2"><title>{html.escape(name)} · {html.escape(cat)}: {v:.1f}{unit}</title></rect>')
        out.append(f'<text x="{pad_l + ci * group_w + group_w / 2:.1f}" y="{height - pad_b + 16}" text-anchor="middle" fill="#c9d1d9" font-size="11">{html.escape(cat)}</text>')
    lx = pad_l
    for name, color, _ in series:
        out.append(f'<rect x="{lx}" y="{height - 18}" width="11" height="11" fill="{color}" rx="2"/><text x="{lx + 15}" y="{height - 8}" fill="#c9d1d9" font-size="11">{html.escape(name)}</text>')
        lx += 22 + 7 * len(name)
    out.append("</svg>")
    return "".join(out)


def svg_monthly(months: list[str], totals: list[int], rate_a: list[float], rate_b: list[float],
                name_a: str, name_b: str, width: int = 900, height: int = 300,
                title: str = "Monthly trend chart") -> str:
    """Bars = PRs scored per month (left axis); two lines = % rates (right axis)."""
    if not months:
        return "<p class='muted'>No data yet.</p>"
    pad_l, pad_r, pad_b, pad_t = 44, 44, 54, 14
    plot_w, plot_h = width - pad_l - pad_r, height - pad_b - pad_t
    top = max(totals + [1]) * 1.15
    step = plot_w / len(months)
    esc_title = html.escape(title)
    out = [f'<svg viewBox="0 0 {width} {height}" width="100%" role="img" aria-label="{esc_title}" style="max-width:{width}px"><title>{esc_title}</title>']
    for k in range(5):
        gy = pad_t + plot_h - plot_h * k / 4
        out.append(f'<line x1="{pad_l}" x2="{width - pad_r}" y1="{gy:.1f}" y2="{gy:.1f}" stroke="#21262d"/>')
        out.append(f'<text x="{pad_l - 6}" y="{gy + 4:.1f}" text-anchor="end" fill="#8b949e" font-size="10">{top * k / 4:.0f}</text>')
        out.append(f'<text x="{width - pad_r + 6}" y="{gy + 4:.1f}" fill="#8b949e" font-size="10">{25 * k}%</text>')
    for i, m in enumerate(months):
        bh = plot_h * totals[i] / top
        x = pad_l + i * step + step * 0.2
        out.append(f'<rect x="{x:.1f}" y="{pad_t + plot_h - bh:.1f}" width="{step * 0.6:.1f}" height="{bh:.1f}" fill="#30363d" rx="2"><title>{m}: {totals[i]} PRs scored</title></rect>')
        out.append(f'<text x="{pad_l + i * step + step / 2:.1f}" y="{height - pad_b + 16}" text-anchor="middle" fill="#c9d1d9" font-size="10">{m[2:]}</text>')
    for vals, color, name in ((rate_a, C_ADV, name_a), (rate_b, C_BLOCK, name_b)):
        pts = " ".join(f"{pad_l + i * step + step / 2:.1f},{pad_t + plot_h - plot_h * v / 100:.1f}" for i, v in enumerate(vals))
        out.append(f'<polyline points="{pts}" fill="none" stroke="{color}" stroke-width="2.5"/>')
        for i, v in enumerate(vals):
            out.append(f'<circle cx="{pad_l + i * step + step / 2:.1f}" cy="{pad_t + plot_h - plot_h * v / 100:.1f}" r="3.5" fill="{color}"><title>{name} {months[i]}: {v:.1f}%</title></circle>')
    lx = pad_l
    for name, color in (("PRs scored (left axis)", "#30363d"), (name_a + " (right axis)", C_ADV), (name_b + " (right axis)", C_BLOCK)):
        out.append(f'<rect x="{lx}" y="{height - 18}" width="11" height="11" fill="{color}" rx="2"/><text x="{lx + 15}" y="{height - 8}" fill="#c9d1d9" font-size="11">{html.escape(name)}</text>')
        lx += 30 + 7 * len(name)
    out.append("</svg>")
    return "".join(out)


def pct(n: int, d: int) -> str:
    return f"{(100.0 * n / d):.1f}%" if d else "n/a"


def med_hours(vals: list[float]) -> str:
    if not vals:
        return "n/a"
    m = statistics.median(vals)
    return f"{m:.1f}h ({m / 24.0:.1f}d)" if m >= 24 else f"{m:.1f}h"


def load_rows() -> list[dict]:
    rows = [json.loads(l) for l in ROWS.read_text(encoding="utf-8").splitlines() if l.strip()]
    if RESCORED_ROWS.is_file():
        rescored = {int(r["number"]): r for r in
                    (json.loads(l) for l in RESCORED_ROWS.read_text(encoding="utf-8").splitlines() if l.strip())}
        rows = [rescored.get(int(r["number"]), r) for r in rows]
    return rows


def calibration() -> dict | None:
    """Before/after diff against the pre-fix run; persisted so the published proof does not need the backup."""
    if not PRE_FIX_ROWS.is_file():
        return json.loads(CALIBRATION_JSON.read_text(encoding="utf-8")) if CALIBRATION_JSON.is_file() else None

    def load(path: Path) -> dict:
        return {
            int(r["number"]): r
            for r in (json.loads(l) for l in path.read_text(encoding="utf-8").splitlines() if l.strip())
        }

    before = load(PRE_FIX_ROWS)
    after = {int(r["number"]): r for r in load_rows()}

    def summary(rs) -> dict:
        human = [r for r in rs if not is_bot(r.get("author", ""))]
        return {
            "blocked": sum(1 for r in rs if r["status"] == "blocked"),
            "human_blocked_merged": sum(1 for r in human if r["status"] == "blocked" and r["outcome"] == "merged"),
            "human_blocked_closed_unmerged": sum(
                1 for r in human if r["status"] == "blocked" and r["outcome"] == "closed_unmerged"),
        }

    changed = []
    for n, b in sorted(before.items(), reverse=True):
        a = after.get(n)
        if a is None:
            continue
        if (b["status"], sorted(b.get("blocking_rules") or [])) != (a["status"], sorted(a.get("blocking_rules") or [])):
            changed.append({
                "pr": n, "html_url": a.get("html_url"), "outcome": a["outcome"],
                "before_status": b["status"], "before_blocking_rules": sorted(b.get("blocking_rules") or []),
                "after_status": a["status"], "after_blocking_rules": sorted(a.get("blocking_rules") or []),
            })
    data = {"before": summary(before.values()), "after": summary(after.values()), "changed_prs": changed}
    CALIBRATION_JSON.write_text(json.dumps(data, indent=2), encoding="utf-8")
    return data


REASON_TEXT = {
    "patch_apply_empty": "GitHub patch did not apply to the stored base files (the PR changes nothing the harness can rebuild)",
    "missing_base_files": "A changed file was missing at the recorded base commit, so the base could not be rebuilt",
    "no_text_patch": "GitHub returned no text patch (binary files or a diff too large for the API)",
    "timeout": "The run exceeded the harness limit of 120 seconds per PR on a shared machine",
    "cli_rc_2": "aiv-cli stopped with exit code 2: doc-integrity read a Markdown link that is not a valid Windows path "
                "(fixed in 3.0.2)",
    "cli_rc_3": "aiv-cli stopped with exit code 3 (a Git error while reading the rebuilt change)",
    "file_over_2mib": "A changed file is larger than the 2 MiB that aiv-cli reads per file (for example a regenerated "
                      "uv.lock). aiv-cli stops with exit code 3 instead of skipping the file",
    "relative_import_crash": "aiv-cli stopped with exit code 2: the dependency gate crashed on a relative Python "
                             "import such as `from .. import Self` (fixed in 3.0.3)",
}


def reason_key(reason: str) -> str:
    if "File exceeds 2097152 bytes" in (reason or ""):
        return "file_over_2mib"
    if "Index 0 out of bounds" in (reason or ""):
        return "relative_import_crash"
    return re.sub(r"\(.*$", "", (reason or "unknown").split(":", 1)[0])


def write_csv_parts(text: str) -> list[str]:
    """Write per_pr_verdicts.csv, or numbered parts with the same header when it is over CSV_PART_LIMIT."""
    out_dir = PER_PR_CSV.parent
    for old in out_dir.glob(PER_PR_CSV.stem + "-*.csv"):
        old.unlink()
    if len(text.encode("utf-8")) <= CSV_PART_LIMIT:
        PER_PR_CSV.write_text(text, encoding="utf-8", newline="")
        return [PER_PR_CSV.name]
    PER_PR_CSV.unlink(missing_ok=True)
    header, *lines = text.splitlines(keepends=True)
    parts: list[list[str]] = [[]]
    size = len(header.encode("utf-8"))
    for line in lines:
        n = len(line.encode("utf-8"))
        if parts[-1] and size + n > CSV_PART_LIMIT:
            parts.append([])
            size = len(header.encode("utf-8"))
        parts[-1].append(line)
        size += n
    names = []
    for i, chunk in enumerate(parts, 1):
        name = f"{PER_PR_CSV.stem}-{i}.csv"
        (out_dir / name).write_text(header + "".join(chunk), encoding="utf-8", newline="")
        names.append(name)
    return names


def pack_client_rows(client_rows: list[dict]) -> tuple[str, str]:
    """Each repeated string (status, bucket, label, rule, finding, author) is stored once and referenced by index."""
    table: dict[str, int] = {}

    def ix(s: str) -> int:
        return table.setdefault(s or "", len(table))

    packed = [[
        r["n"], ix(r["o"]), ix(r["s"]), ix(r["a"]), 1 if r["bot"] else 0, ix(r["b"]),
        [ix(x) for x in r["l"]], [ix(x) for x in r["br"]], [ix(x) for x in r["ar"]], [ix(x) for x in r["f"]],
        ix(r["v"]), r["t"],
    ] for r in client_rows]

    def js(v) -> str:
        return json.dumps(v, separators=(",", ":")).replace("</", "<\\/")

    return js(list(table)), js(packed)


def exempt_author(author: str) -> bool:
    """Same match as PrMetadataGate.DEFAULT_EXEMPT_AUTHORS."""
    a = (author or "").strip().lower()
    return a.endswith("[bot]") or a in ("dependabot", "renovate", "github-actions")


def unscored_table(rows: list[dict]) -> list[tuple[str, str, int, list[dict]]]:
    groups: dict[str, list[dict]] = defaultdict(list)
    for r in rows:
        if r["status"] in ("unscored", "error"):
            groups[reason_key(r.get("reason", ""))].append(r)
    return sorted(
        ((k, REASON_TEXT.get(k, k), len(v), sorted(v, key=lambda r: -int(r["number"]))[:5]) for k, v in groups.items()),
        key=lambda t: -t[2],
    )


MISSING_TESTS_REPLAY = HERE / "results" / "missing_tests_replay.json"
AREA_TITLE_RE = re.compile(r"^[A-Z][\w-]*(,\s*[A-Z][\w-]*)*:\s")
REPLAY_COLS = [
    ("human_as_reported", "Human, as reported"),
    ("human_302", "Human, 3.0.2 defaults"),
    ("human_302_full", "Human, 3.0.2 in a full checkout"),
    ("human_302_full_area", "Human, full checkout + allow_area_prefixes"),
    ("bot_as_reported", "Bot, as reported"),
    ("bot_302", "Bot, 3.0.2 defaults"),
]
REPLAY_LABELS = ("aiv:review-ready", "aiv:needs-intent", "aiv:needs-tests", "aiv:needs-fix")


def readiness_replay(rows: list[dict]) -> dict | None:
    """Readiness as reported, then replayed with 3.0.2 defaults from stored findings and replay_missing_tests.py."""
    if not MISSING_TESTS_REPLAY.is_file():
        return None
    mt = json.loads(MISSING_TESTS_REPLAY.read_text(encoding="utf-8"))
    scored = [r for r in rows if r["status"] in ("blocked", "passed")]

    def replayed(r: dict, mode: str | None, area: bool) -> list[str]:
        adv = list(r.get("advisory_rules") or [])
        if exempt_author(r.get("author", "")):
            adv = [x for x in adv if not x.startswith("pr-metadata")]
        if area and AREA_TITLE_RE.match(r.get("title") or ""):
            adv = [x for x in adv if x != "pr-metadata.title-prefix"]
        entry = mt.get(str(r["number"])) or {}
        if mode and entry.get(mode) == []:
            adv = [x for x in adv if x != "test-adequacy.missing-tests"]
        return readiness({**r, "advisory_rules": adv})

    def rates(group: list[dict], fn) -> dict:
        c = Counter(lab for r in group for lab in fn(r))
        return {"n": len(group), **{lab: c[lab] for lab in REPLAY_LABELS}}

    humans = [r for r in scored if not is_bot(r.get("author", ""))]
    bots = [r for r in scored if is_bot(r.get("author", ""))]
    return {
        "human_as_reported": rates(humans, readiness),
        "human_302": rates(humans, lambda r: replayed(r, "partial", False)),
        "human_302_full": rates(humans, lambda r: replayed(r, "full", False)),
        "human_302_full_area": rates(humans, lambda r: replayed(r, "full", True)),
        "bot_as_reported": rates(bots, readiness),
        "bot_302": rates(bots, lambda r: replayed(r, "partial", False)),
    }


def replay_html(replay: dict | None) -> str:
    if not replay:
        return ""
    head = "".join(f"<th>{html.escape(t)}</th>" for _, t in REPLAY_COLS)
    body = "".join(
        f"<tr><td><span class='pill'>{lab}</span></td>"
        + "".join(f"<td>{replay[k][lab]:,} ({pct(replay[k][lab], replay[k]['n'])})</td>" for k, _ in REPLAY_COLS)
        + "</tr>"
        for lab in REPLAY_LABELS
    )
    return f"""
    <h2>Readiness after the 3.0.2 calibration (replayed)</h2>
    <p class="muted">Replayed from the stored findings, not a new run (<code>replay_missing_tests.py</code>). 3.0.2 defaults:
    <code>pr-metadata</code> skips bot authors, and <code>test-adequacy.missing-tests</code> skips a production file whose diff only
    changes comments or blank lines. This harness rebuilds only the files a PR touches, so the gate cannot see an existing
    conventional test elsewhere in the repository; the full-checkout column looks up tests in the repository tree at the PR base
    commit, as a CI checkout would. The last human column also sets <code>pr-metadata.allow_area_prefixes: true</code>, which
    matches {PROJECT}'s <code>Area: change</code> titles. Hard blocks are unchanged.</p>
    <table><thead><tr><th>Label</th>{head}</tr></thead><tbody>{body}</tbody></table>"""


def main() -> int:
    rows = [split_rules(r) for r in load_rows()]
    index_list = json.loads(INDEX.read_text(encoding="utf-8")) if INDEX.is_file() else []
    meta_by_num = {int(p["number"]): p for p in index_list}
    created = sorted((p.get("created_at") or "")[:10] for p in index_list if p.get("created_at"))
    window_from, window_to = (created[0], created[-1]) if created else ("?", "?")
    outcomes = ["merged", "closed_unmerged", "open"]

    human_rows = [r for r in rows if not is_bot(r.get("author", ""))]
    bot_rows = [r for r in rows if is_bot(r.get("author", ""))]
    human_scored = [r for r in human_rows if r["status"] in ("blocked", "passed")]

    status = Counter(r["status"] for r in rows)
    human_status = Counter(r["status"] for r in human_rows)
    by_outcome = {o: Counter() for o in outcomes}
    human_by_outcome = {o: Counter() for o in outcomes}
    for r in rows:
        by_outcome.setdefault(r["outcome"], Counter())[r["status"]] += 1
    for r in human_rows:
        human_by_outcome.setdefault(r["outcome"], Counter())[r["status"]] += 1

    wf_counts = defaultdict(Counter)
    wf_latency = defaultdict(lambda: defaultdict(list))
    wf_samples = defaultdict(list)
    client_rows = []

    with io.StringIO(newline="") as csv_buf:
        w = csv.writer(csv_buf)
        w.writerow([
            "pr_number", "html_url", "outcome", "status", "author", "author_association", "is_bot",
            "waterfall_bucket", "aiv_labels", "blocking_rules", "advisory_rules", "title",
        ])
        for r in sorted(rows, key=lambda x: -int(x["number"])):
            m = meta_by_num.get(int(r["number"]), {})
            b = waterfall_bucket(r, m)
            o = r["outcome"]
            labs = aiv_labels(r)
            blk_rules = r.get("blocking_rules") or []
            adv_rules = [x for x in (r.get("advisory_rules") or []) if not x.startswith(("review-routing.", "change-category.", "review-effort."))]
            wf_counts[b][o] += 1
            if len(wf_samples[b]) < 5:
                wf_samples[b].append(r)
            end_ts = m.get("merged_at") if o == "merged" else m.get("closed_at")
            h = hours_between(m.get("created_at") or r.get("created_at"), end_ts)
            if h is not None:
                wf_latency[b][o].append(h)
            w.writerow([
                r["number"], r.get("html_url", ""), o, r["status"], r.get("author", ""),
                r.get("author_association", ""), is_bot(r.get("author", "")), b,
                ";".join(labs), ";".join(blk_rules), ";".join(adv_rules),
                (r.get("title") or "").replace("\n", " "),
            ])
            findings_text = [explain_rule(x) for x in blk_rules] + [explain_rule(x) for x in adv_rules]
            if r["status"] in ("unscored", "error"):
                findings_text = [r.get("reason") or r["status"]]
            validation = (
                "Closed without merge. AIV flagged it at open time; closure reason not verified." if (r["status"] == "blocked" and o == "closed_unmerged")
                else "Still open. AIV flags it before a committer reviews." if (r["status"] == "blocked" and o == "open")
                else "Merged anyway. Open the PR to check: fixed in a later commit, or a false positive." if (r["status"] == "blocked" and o == "merged")
                else ""
            )
            eb = effort_band(r)
            if eb != "none" and r["status"] in ("blocked", "passed"):
                findings_text = findings_text + [f"Review effort finding: {eb}"]
            client_rows.append({
                "n": int(r["number"]),
                "u": r.get("html_url", ""),
                "o": o,
                "s": r["status"],
                "a": r.get("author", ""),
                "bot": is_bot(r.get("author", "")),
                "b": b,
                "l": labs,
                "br": blk_rules,
                "ar": adv_rules,
                "f": findings_text[:8],
                "v": validation,
                "t": (r.get("title") or "")[:120],
            })
        csv_names = write_csv_parts(csv_buf.getvalue())
    csv_links = ", ".join(f'<a href="{n}">{n}</a>' for n in csv_names)
    data_links = f'<a href="proof.json">proof.json</a>, {csv_links}' + (
        ', <a href="calibration.json">calibration.json</a>' if CALIBRATION_JSON.is_file() else "")

    hard_rules = Counter()
    hard_by_outcome = defaultdict(Counter)
    for r in rows:
        if r["status"] == "blocked":
            for rule in r.get("blocking_rules") or []:
                hard_rules[rule] += 1
                hard_by_outcome[rule][r["outcome"]] += 1

    human_scored_by_o = Counter(r["outcome"] for r in human_scored)
    ready = defaultdict(Counter)
    effort = defaultdict(Counter)
    for r in human_scored:
        for lab in readiness(r):
            ready[lab][r["outcome"]] += 1
        effort[effort_band(r)][r["outcome"]] += 1

    closed_human_scored = [r for r in human_scored if r["outcome"] == "closed_unmerged"]
    flagged_closed_hard = [r for r in closed_human_scored if r["status"] == "blocked"]
    flagged_closed_not_ready = [r for r in closed_human_scored if readiness(r) != ["aiv:review-ready"]]

    ext = [r for r in human_scored if r.get("author_association") in EXTERNAL]
    member = [r for r in human_scored if r.get("author_association") not in EXTERNAL]
    ext_by_author = defaultdict(list)
    for r in ext:
        ext_by_author[r.get("author", "unknown")].append(r)
    bulk_authors = sorted(((a, rs) for a, rs in ext_by_author.items() if len(rs) >= 5), key=lambda kv: -len(kv[1]))[:20]

    blocked_all = sorted((r for r in rows if r["status"] == "blocked"), key=lambda r: -r["number"])
    blocked_merged = [r for r in blocked_all if r["outcome"] == "merged"]
    blocked_merged_human = [r for r in blocked_merged if not is_bot(r.get("author", ""))]
    reasons = Counter(r.get("reason", "")[:45] for r in rows if r["status"] in ("unscored", "error"))

    wf_order = [
        "1. Automated bot",
        "2. Hard block (objective defect)",
        "3. Multi-smell advisory (>=2)",
        "4. Tangled / high-effort scope",
        "5. Clean (self-declared AI use)",
        "6. Clean standard / fast-track",
        "7. Unscored / error",
    ]

    calib = calibration()
    replay = readiness_replay(rows)
    unscored = unscored_table(rows)
    unscored_html = "".join(
        f"<tr><td><code>{html.escape(k)}</code></td><td>{html.escape(text)}</td><td>{n:,}</td><td>{pr_links(sample)}</td></tr>"
        for k, text, n, sample in unscored
    )
    proof = {
        "cli": CLI_LABEL,
        "calibration": {k: v for k, v in (calib or {}).items() if k != "changed_prs"} or None,
        "calibration_changed_pr_count": len((calib or {}).get("changed_prs") or []),
        "repo": REPO,
        "window": f"PRs created {window_from} to {window_to}",
        "prs_in_window": len(index_list),
        "rows": len(rows),
        "bot_rows": len(bot_rows),
        "human_rows": len(human_rows),
        "status": dict(status),
        "human_status": dict(human_status),
        "by_outcome": {k: dict(v) for k, v in by_outcome.items()},
        "human_by_outcome": {k: dict(v) for k, v in human_by_outcome.items()},
        "waterfall": {b: dict(wf_counts[b]) for b in wf_order},
        "hard_rules": hard_rules.most_common(),
        "readiness_human_by_outcome": {k: dict(v) for k, v in ready.items()},
        "effort_human_by_outcome": {k: dict(v) for k, v in effort.items()},
        "closed_unmerged_human_scored": len(closed_human_scored),
        "closed_unmerged_hard_blocked": len(flagged_closed_hard),
        "closed_unmerged_not_review_ready": len(flagged_closed_not_ready),
        "blocked_merged_count": len(blocked_merged),
        "unscored_reasons": {k: n for k, _, n, _ in unscored},
        "readiness_replay": replay,
    }
    PROOF_JSON.write_text(json.dumps(proof, indent=2), encoding="utf-8")

    # Markdown report
    L: list[str] = [
        f"# {REPORT_TITLE}",
        "",
        f"- **Tool:** `{CLI_LABEL}` (23-gate policy `benchmarks/industry-e2e/policy-23`, deterministic offline, zero LLM calls)",
        f"- **Corpus:** `{REPO}` PRs created `{window_from}` to `{window_to}` ({len(index_list):,} in window, {len(rows):,} processed: {len(human_rows):,} human, {len(bot_rows):,} automated bot)",
        f"- **Interactive report (click any PR to check it on GitHub):** {PAGES_URL}",
        "- **Full per-PR CSV:** " + ", ".join(f"`{n}`" for n in csv_names) + " (next to this file)",
        "",
        "## 1. Executive Summary (Human PRs, Bots Isolated)",
        "",
        "| Outcome | Human PRs | Blocked | Passed | Unscored | Error | Block rate (of scored) |",
        "|---|---:|---:|---:|---:|---:|---:|",
    ]
    for o in outcomes + ["total"]:
        c = human_status if o == "total" else human_by_outcome.get(o, Counter())
        n = sum(c.values())
        s = c["blocked"] + c["passed"]
        L.append(f"| {o} | {n:,} | {c['blocked']:,} | {c['passed']:,} | {c['unscored']:,} | {c['error']:,} | {pct(c['blocked'], s)} |")
    L += [
        "",
        "## 2. 7-Bucket Mutually Exclusive Waterfall",
        "",
        "| Bucket | Merged | Closed unmerged | Open | Median merge | Median close | Sample PRs |",
        "|---|---:|---:|---:|---:|---:|---|",
    ]
    for b in wf_order:
        c = wf_counts[b]
        samples = ", ".join(f"[#{r['number']}]({r['html_url']})" for r in wf_samples[b])
        L.append(f"| {b} | {c['merged']:,} | {c['closed_unmerged']:,} | {c['open']:,} | {med_hours(wf_latency[b]['merged'])} | {med_hours(wf_latency[b]['closed_unmerged'])} | {samples} |")
    L += [
        "",
        "## 3. Reviewer-Time Sensitivity (Parameterized)",
        "",
        "| Scope | Flagged closed-unmerged PRs | @ 5 min/PR | @ 10 min/PR | @ 15 min/PR |",
        "|---|---:|---:|---:|---:|",
        f"| Hard-blocked (`aiv:needs-fix`) | {len(flagged_closed_hard):,} | {len(flagged_closed_hard)*5/60:.1f} hrs | {len(flagged_closed_hard)*10/60:.1f} hrs | {len(flagged_closed_hard)*15/60:.1f} hrs |",
        f"| All not-review-ready (`needs-fix`/`tests`/`intent`/`issue`) | {len(flagged_closed_not_ready):,} | {len(flagged_closed_not_ready)*5/60:.1f} hrs | {len(flagged_closed_not_ready)*10/60:.1f} hrs | {len(flagged_closed_not_ready)*15/60:.1f} hrs |",
        "",
        "## 4. Every Blocked PR",
        "",
        "| PR | Outcome | AIV labels | What AIV found | Title |",
        "|---|---|---|---|---|",
    ]
    for r in blocked_all:
        t = (r["title"] or "").replace("|", "\\|")
        labs = ", ".join(f"`{x}`" for x in aiv_labels(r))
        what = "; ".join(explain_rule(x) for x in (r.get("blocking_rules") or []))
        L.append(f"| [#{r['number']}]({r['html_url']}) | {r['outcome']} | {labs} | {what} | {t} |")
    if calib:
        b, a = calib["before"], calib["after"]
        L += [
            "",
            "## 5. Calibration: False Positives Found in This Run and Fixed",
            "",
            "| | Before fixes | After fixes |",
            "|---|---:|---:|",
            f"| Hard-blocked PRs (all) | {b['blocked']} | {a['blocked']} |",
            f"| Human PRs blocked but merged | {b['human_blocked_merged']} | {a['human_blocked_merged']} |",
            f"| Human PRs blocked and closed unmerged | {b['human_blocked_closed_unmerged']} | {a['human_blocked_closed_unmerged']} |",
            "",
            "| Area | False positive | Fix | Example PR |",
            "|---|---|---|---|",
        ]
        for area, problem, fix, pr in CALIBRATION_FIXES:
            strip = lambda s: re.sub(r"</?code>", "`", s)  # noqa: E731
            L.append(f"| {area} | {strip(problem)} | {strip(fix)} | [#{pr}](https://github.com/{REPO}/pull/{pr}) |")
        L += ["", f"Every PR whose verdict changed ({len(calib['changed_prs'])}) is listed in `calibration.json`."]
    L += ["", "## Why Some PRs Were Not Scored", "", "| Reason | Meaning | PRs |", "|---|---|---:|"]
    L += [f"| `{k}` | {text} | {n:,} |" for k, text, n, _ in unscored]
    if replay:
        L += ["", "## Readiness After the 3.0.2 Calibration (Replayed)", "",
              "| Label | " + " | ".join(t for _, t in REPLAY_COLS) + " |",
              "|---|" + "---:|" * len(REPLAY_COLS)]
        for lab in REPLAY_LABELS:
            L.append(f"| {lab} | " + " | ".join(
                f"{replay[k][lab]:,} ({pct(replay[k][lab], replay[k]['n'])})" for k, _ in REPLAY_COLS) + " |")
    REPORT_MD.write_text("\n".join(L) + "\n", encoding="utf-8")

    # Multi-tab interactive HTML report
    wf_html_rows = "".join(
        f"<tr><td>{html.escape(b)}</td><td>{wf_counts[b]['merged']:,}</td><td>{wf_counts[b]['closed_unmerged']:,}</td>"
        f"<td>{wf_counts[b]['open']:,}</td><td>{med_hours(wf_latency[b]['merged'])}</td><td>{med_hours(wf_latency[b]['closed_unmerged'])}</td>"
        f"<td>{pr_links(wf_samples[b])}</td></tr>"
        for b in wf_order
    )
    ready_html_rows = "".join(
        f"<tr><td><span class='pill'>{lab}</span></td>"
        + "".join(f"<td>{ready[lab][o]:,} ({pct(ready[lab][o], human_scored_by_o[o])})</td>" for o in outcomes)
        + "</tr>"
        for lab in ["aiv:review-ready", "aiv:needs-fix", "aiv:needs-intent", "aiv:needs-tests", "aiv:needs-issue"]
    )
    bulk_html_rows = "".join(
        f"<tr><td><code>{html.escape(a)}</code></td><td>{len(rs)}</td>"
        f"<td>{sum(1 for r in rs if r['outcome']=='merged')}</td>"
        f"<td>{sum(1 for r in rs if r['outcome']=='closed_unmerged')}</td>"
        f"<td>{sum(1 for r in rs if r['status']=='blocked')}</td>"
        f"<td>{sum(1 for r in rs if readiness(r)==['aiv:review-ready'])}</td></tr>"
        for a, rs in bulk_authors
    )

    # ---- Charts (all computed from rows.jsonl + index.json) ----
    st_colors = {"passed": C_PASS, "blocked": C_BLOCK, "unscored": C_SKIP, "error": C_GREY}
    chart_status = svg_hbars(
        [(o.replace("_", " "), [(by_outcome.get(o, Counter())[s], st_colors[s], f"{o} {s}: {by_outcome.get(o, Counter())[s]}")
                                for s in ("passed", "blocked", "unscored", "error")]) for o in outcomes],
        label_w=150,
    )

    ready_order = ["aiv:review-ready", "aiv:needs-fix", "aiv:needs-tests", "aiv:needs-intent", "aiv:needs-issue"]
    chart_ready = svg_grouped(
        [lab.replace("aiv:", "") for lab in ready_order],
        [(name, color, [100.0 * ready[lab][o] / human_scored_by_o[o] if human_scored_by_o[o] else 0.0 for lab in ready_order])
         for o, name, color in (("merged", "merged", C_MERGED), ("closed_unmerged", "closed unmerged", C_CLOSED), ("open", "open", C_OPEN))],
    )

    scored_all = [r for r in rows if r["status"] in ("blocked", "passed")]
    gate_items = []
    for g in GATES_23:
        b = sum(1 for r in scored_all if g in (r.get("blocking_gates") or []))
        a = sum(1 for r in scored_all if g in (r.get("advisory_gates") or []))
        s = sum(1 for r in scored_all if g in (r.get("skipped_gates") or []))
        gate_items.append((g, [(b, C_BLOCK, f"{g}: blocked {b} PRs"), (a, C_ADV, f"{g}: advisory finding on {a} PRs"),
                               (s, C_SKIP, f"{g}: skipped on {s} PRs")]))
    chart_gates = svg_hbars(gate_items, label_w=150, max_val=max(1, len(scored_all)))

    wf_items = []
    for b in wf_order:
        c = wf_counts[b]
        wf_items.append((b, [(c["merged"], C_MERGED, f"{b} merged: {c['merged']}"),
                             (c["closed_unmerged"], C_CLOSED, f"{b} closed unmerged: {c['closed_unmerged']}"),
                             (c["open"], C_OPEN, f"{b} open: {c['open']}")]))
    chart_wf = svg_hbars(wf_items, label_w=260)

    lat_items = []
    for b in wf_order:
        vals = wf_latency[b]["closed_unmerged"]
        if vals:
            d = statistics.median(vals) / 24.0
            lat_items.append((f"{b} (n={len(vals)})", [(d, C_CLOSED, f"{b}: median {d:.1f} days open before close")]))
    chart_latency = svg_hbars(lat_items, label_w=300, unit=" days") if lat_items else "<p class='muted'>No closed PRs yet.</p>"

    hard_items = [(explain_rule(rule), [(n, C_BLOCK, f"{rule}: {n} PRs")]) for rule, n in hard_rules.most_common(10)]
    chart_hard = svg_hbars(hard_items, label_w=320) if hard_items else "<p class='muted'>No hard blocks yet.</p>"

    adv_counter = Counter(
        rule for r in human_scored for rule in set(r.get("advisory_rules") or [])
        if not rule.startswith(("review-routing.", "change-category.", "review-effort."))
    )
    adv_items = [(explain_rule(rule)[:48], [(n, C_ADV, f"{rule}: {n} PRs")]) for rule, n in adv_counter.most_common(12)]
    chart_adv = svg_hbars(adv_items, label_w=340) if adv_items else "<p class='muted'>No advisory findings yet.</p>"

    by_month = defaultdict(list)
    for r in human_scored:
        by_month[(r.get("created_at") or "")[:7]].append(r)
    months = sorted(m for m in by_month if m)
    m_tot = [len(by_month[m]) for m in months]
    m_notready = [100.0 * sum(1 for r in by_month[m] if readiness(r) != ["aiv:review-ready"]) / len(by_month[m]) for m in months]
    m_block = [100.0 * sum(1 for r in by_month[m] if r["status"] == "blocked") / len(by_month[m]) for m in months]
    chart_month = svg_monthly(months, m_tot, m_notready, m_block, "% not review-ready", "% hard-blocked")

    closed_smell = wf_counts["3. Multi-smell advisory (>=2)"]["closed_unmerged"]
    merged_smell = wf_counts["3. Multi-smell advisory (>=2)"]["merged"]
    closed_strong = len(flagged_closed_hard) + closed_smell
    smell_lift = (
        (closed_smell / human_scored_by_o["closed_unmerged"]) / (merged_smell / human_scored_by_o["merged"])
        if (human_scored_by_o["closed_unmerged"] and human_scored_by_o["merged"] and merged_smell) else 0.0
    )

    merged_hard_rate = len(blocked_merged_human) / human_scored_by_o["merged"] if human_scored_by_o["merged"] else 0.0
    closed_hard_rate = (
        len(flagged_closed_hard) / human_scored_by_o["closed_unmerged"] if human_scored_by_o["closed_unmerged"] else 0.0
    )
    hard_sentence = (
        f"<b>Hard blocks</b> are rare and lean toward closed PRs ({pct(len(flagged_closed_hard), human_scored_by_o['closed_unmerged'])} "
        f"closed vs {pct(len(blocked_merged_human), human_scored_by_o['merged'])} merged), but the counts are small. "
        f"Each of the {len(blocked_merged_human)} human PRs that were blocked and still merged is listed in the Hard Blocks tab for checking."
        if closed_hard_rate > merged_hard_rate else
        f"<b>Hard blocks</b> do not separate yet ({pct(len(flagged_closed_hard), human_scored_by_o['closed_unmerged'])} closed vs "
        f"{pct(len(blocked_merged_human), human_scored_by_o['merged'])} merged); check the blocked-but-merged list for false positives."
    )
    calib_html = ""
    if calib:
        cb, ca = calib["before"], calib["after"]
        changed = calib["changed_prs"]
        fix_rows = "".join(
            f"<tr><td>{html.escape(area)}</td><td>{problem}</td><td>{fix}</td>"
            f"<td><a href='https://github.com/{REPO}/pull/{pr}' target='_blank'>#{pr}</a></td></tr>"
            for area, problem, fix, pr in CALIBRATION_FIXES
        )
        changed_links = " ".join(
            f"<a href='{html.escape(c['html_url'] or '')}' target='_blank' "
            f"title='{html.escape(c['outcome'])}: {html.escape(', '.join(c['before_blocking_rules']) or c['before_status'])} "
            f"-> {html.escape(', '.join(c['after_blocking_rules']) or c['after_status'])}'>#{c['pr']}</a>"
            for c in changed
        )
        calib_html = f"""
    <h2>Calibration: False Positives Found in This Run and Fixed</h2>
    <p class="muted">The first full run blocked merged PRs that a committer had accepted. Each was opened, the cause was found, and the gate (or the benchmark harness) was fixed with a regression test. Only PRs that could change were re-scored with the fixed build.</p>
    <table><thead><tr><th></th><th>Before fixes</th><th>After fixes</th></tr></thead><tbody>
      <tr><td>Hard-blocked PRs (all)</td><td>{cb['blocked']}</td><td>{ca['blocked']}</td></tr>
      <tr><td>Human PRs blocked but merged</td><td>{cb['human_blocked_merged']}</td><td>{ca['human_blocked_merged']}</td></tr>
      <tr><td>Human PRs blocked and closed unmerged</td><td>{cb['human_blocked_closed_unmerged']}</td><td>{ca['human_blocked_closed_unmerged']}</td></tr>
    </tbody></table>
    <table><thead><tr><th>Area</th><th>False positive</th><th>Fix</th><th>Example PR</th></tr></thead><tbody>{fix_rows}</tbody></table>
    <p class="muted">PRs whose verdict changed ({len(changed)}; hover for before and after): {changed_links}</p>"""

    strings_json, packed_json = pack_client_rows(client_rows)
    REPORT_HTML.write_text(
        f"""<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>{REPORT_TITLE}</title>
<style>
*{{box-sizing:border-box}}
body{{font-family:Segoe UI,Arial,sans-serif;margin:0;background:#0d1117;color:#e6edf3;line-height:1.45}}
header{{background:#161b22;border-bottom:1px solid #30363d;padding:18px 28px}}
header .crumb{{font-size:12px;margin-bottom:6px;color:#8b949e}}
header h1{{margin:0;font-size:21px}} header .sub{{color:#8b949e;font-size:13px;margin-top:4px}}
nav.tabs{{display:flex;flex-wrap:wrap;gap:6px;background:#161b22;padding:10px 28px 0;border-bottom:1px solid #30363d;position:sticky;top:0;z-index:10}}
nav.tabs button{{background:transparent;border:1px solid transparent;border-bottom:none;color:#8b949e;padding:9px 14px;cursor:pointer;font-size:13px;border-radius:6px 6px 0 0}}
nav.tabs button:hover{{color:#e6edf3;background:#21262d}}
nav.tabs button.active{{color:#e6edf3;background:#0d1117;border-color:#30363d;font-weight:600}}
main{{max-width:1320px;margin:20px auto;padding:0 24px 60px}}
.panel{{display:none}} .panel.active{{display:block}}
.cards{{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:12px;margin:14px 0 20px}}
.card{{background:#161b22;border:1px solid #30363d;border-radius:8px;padding:14px}}
.card .n{{font-size:24px;font-weight:600}} .card .l{{color:#8b949e;font-size:12px;margin-top:2px}}
.callout{{background:#161b22;border-left:4px solid #58a6ff;padding:14px 16px;border-radius:6px;margin:16px 0;font-size:13px}}
.controls{{display:flex;flex-wrap:wrap;gap:10px;margin:12px 0;align-items:center}}
input,select{{background:#161b22;border:1px solid #30363d;color:#e6edf3;padding:7px 10px;border-radius:6px;font-size:13px}}
input{{min-width:0;flex:1 1 220px;max-width:360px;width:100%}}
.table-wrap{{overflow-x:auto;-webkit-overflow-scrolling:touch;margin:10px 0}}
table{{border-collapse:collapse;width:100%;font-size:13px;margin:10px 0}}
th,td{{text-align:left;padding:7px 9px;border-bottom:1px solid #21262d;vertical-align:top}}
th{{color:#8b949e;font-weight:600;background:#161b22;position:sticky;top:43px}}
a{{color:#58a6ff;text-decoration:none}} a:hover{{text-decoration:underline}}
.pill{{display:inline-block;padding:2px 7px;border-radius:12px;font-size:11px;margin:1px 3px 1px 0;background:#21262d;border:1px solid #30363d;white-space:nowrap}}
.pill.fix{{background:#3d1a1a;border-color:#f85149;color:#ff7b72}}
.pill.ready{{background:#132f1e;border-color:#3fb950;color:#56d364}}
.pill.warn{{background:#33270d;border-color:#d29922;color:#e3b341}}
.badge{{display:inline-block;padding:2px 6px;border-radius:4px;font-size:11px;font-weight:600}}
.badge.merged{{background:#2b1d42;color:#d2a8ff}} .badge.closed_unmerged{{background:#3d1a1a;color:#ff7b72}} .badge.open{{background:#132f1e;color:#56d364}}
.muted{{color:#8b949e;font-size:12px}}
.chart{{background:#0d1117;border:1px solid #30363d;border-radius:8px;padding:14px 16px;margin:16px 0}}
.chart h3{{margin:0 0 4px;font-size:15px}}
@media (max-width:760px){{
  header{{padding:14px 16px}}
  nav.tabs{{padding:8px 12px 0;position:static}}
  main{{padding:0 14px 40px}}
  th{{position:static}}
}}
</style></head><body>
<header>
  <div class="crumb"><a href="../index.html">AIV Home</a> · <a href="../benchmark/index.html">Benchmarks</a></div>
  <h1>{REPORT_TITLE}</h1>
  <div class="sub">{CLI_LABEL} · 23-gate deterministic offline run (zero LLM calls) · <b>{len(rows):,} of {len(index_list):,} PRs in the window processed</b> ({len(human_rows):,} human, {len(bot_rows):,} bot) · built {datetime.now().strftime('%Y-%m-%d %H:%M:%S')} · <span id="live"></span> · Click any #PR to verify on GitHub · Data: {data_links}</div>
  <div class="bar" style="height:6px;background:#21262d;border-radius:3px;margin-top:8px"><div style="height:100%;width:{(100.0 * len(rows) / len(index_list)) if index_list else 0:.1f}%;background:#3fb950;border-radius:3px"></div></div>
</header>
<nav class="tabs" id="tabs" role="tablist" aria-label="Report sections">
  <button id="tab-summary" role="tab" aria-selected="true" aria-controls="p-summary" class="active" data-tab="summary">Summary</button>
  <button id="tab-overview" role="tab" aria-selected="false" aria-controls="p-overview" data-tab="overview">Overview &amp; Tables</button>
  <button id="tab-graphs" role="tab" aria-selected="false" aria-controls="p-graphs" data-tab="graphs">Graphs</button>
  <button id="tab-blocked" role="tab" aria-selected="false" aria-controls="p-blocked" data-tab="blocked">Hard Blocks (<span id="c-blocked"></span>)</button>
  <button id="tab-tests" role="tab" aria-selected="false" aria-controls="p-tests" data-tab="tests">Missing Tests (<span id="c-tests"></span>)</button>
  <button id="tab-intent" role="tab" aria-selected="false" aria-controls="p-intent" data-tab="intent">Missing Intent (<span id="c-intent"></span>)</button>
  <button id="tab-smells" role="tab" aria-selected="false" aria-controls="p-smells" data-tab="smells">Smells &amp; High-Effort (<span id="c-smells"></span>)</button>
  <button id="tab-ready" role="tab" aria-selected="false" aria-controls="p-ready" data-tab="ready">Review-Ready (<span id="c-ready"></span>)</button>
  <button id="tab-all" role="tab" aria-selected="false" aria-controls="p-all" data-tab="all">All PRs Explorer (<span id="c-all"></span>)</button>
</nav>
<main>
  <section class="panel active" id="p-summary" role="tabpanel" aria-labelledby="tab-summary">
    <div class="cards">
      <div class="card"><div class="n">{len(human_scored):,}</div><div class="l">Human PRs scored (bots isolated)</div></div>
      <div class="card"><div class="n">{smell_lift:.1f}x</div><div class="l">Multi-smell rate lift (closed vs merged)</div></div>
      <div class="card"><div class="n">{closed_strong:,}</div><div class="l">Closed-unmerged flagged by hard block or 2+ smells</div></div>
      <div class="card"><div class="n">{len(blocked_merged)}</div><div class="l">Blocked but merged (precision audit)</div></div>
    </div>
    <div class="callout">
      <b>What AIV Integrity Gate does:</b><br>
      • Runs <b>23 deterministic gates offline</b> in a single Java 17 jar. Zero LLM calls, zero API cost, no code leaves CI.<br>
      • Reads policy from the protected base commit so a PR cannot weaken its own checks.<br>
      • Never auto-closes, auto-drafts, or auto-merges. <code>aiv triage readiness</code> maps findings to neutral labels (<span class="pill ready">aiv:review-ready</span>, <span class="pill fix">aiv:needs-fix</span>, <span class="pill warn">aiv:needs-tests</span>, <span class="pill warn">aiv:needs-intent</span>, <span class="pill warn">aiv:needs-issue</span>) and <code>aiv triage apply --approve-labels</code> writes labels only.<br>
      • Does not guess AI authorship. Every finding points to a checkable diff fact.
    </div>
    <h2>Where AIV Saves Reviewer Time (Strongest Verified Signals)</h2>
    <p class="muted"><b>Multi-smell (2+ smell gates)</b> is the strongest signal: {pct(closed_smell, human_scored_by_o['closed_unmerged'])} of closed-unmerged PRs vs {pct(merged_smell, human_scored_by_o['merged'])} of merged PRs ({smell_lift:.1f}x). {hard_sentence} The minutes below are a formula for your own team to fill in, not a measured saving:</p>
    <div class="table-wrap"><table><thead><tr><th>Signal on closed-unmerged human PRs</th><th>Flagged PRs</th><th>Median days open before close</th><th>@ 5 min/PR</th><th>@ 10 min/PR</th><th>@ 15 min/PR</th></tr></thead><tbody>
      <tr><td>Hard blocks (<span class="pill fix">aiv:needs-fix</span>)</td><td>{len(flagged_closed_hard):,}</td><td>{med_hours(wf_latency['2. Hard block (objective defect)']['closed_unmerged'])}</td><td>{len(flagged_closed_hard)*5/60:.1f} hrs</td><td>{len(flagged_closed_hard)*10/60:.1f} hrs</td><td>{len(flagged_closed_hard)*15/60:.1f} hrs</td></tr>
      <tr><td>Multi-smell advisory (2+ smell gates)</td><td>{closed_smell:,}</td><td>{med_hours(wf_latency['3. Multi-smell advisory (>=2)']['closed_unmerged'])}</td><td>{closed_smell*5/60:.1f} hrs</td><td>{closed_smell*10/60:.1f} hrs</td><td>{closed_smell*15/60:.1f} hrs</td></tr>
      <tr><td><b>Combined (Hard block + Multi-smell)</b></td><td><b>{closed_strong:,}</b></td><td></td><td><b>{closed_strong*5/60:.1f} hrs</b></td><td><b>{closed_strong*10/60:.1f} hrs</b></td><td><b>{closed_strong*15/60:.1f} hrs</b></td></tr>
    </tbody></table></div>{calib_html}{replay_html(replay)}
  </section>

  <section class="panel" id="p-overview" role="tabpanel" aria-labelledby="tab-overview">
    <div class="cards">
      <div class="card"><div class="n">{len(human_scored):,}</div><div class="l">Human PRs scored (bots isolated)</div></div>
      <div class="card"><div class="n">{human_status['blocked']:,}</div><div class="l">Hard blocks ({pct(human_status['blocked'], len(human_scored))})</div></div>
      <div class="card"><div class="n">{len(blocked_merged)}</div><div class="l">Blocked but merged (precision audit)</div></div>
      <div class="card"><div class="n">{len(flagged_closed_not_ready):,} / {len(closed_human_scored):,}</div><div class="l">Closed-unmerged flagged not-ready ({pct(len(flagged_closed_not_ready), len(closed_human_scored))})</div></div>
    </div>
    <div class="callout">
      <b>How AIV saves reviewer time (before a committer opens the PR):</b><br>
      1) On every PR, AIV runs 23 deterministic gates offline. <code>aiv triage readiness</code> turns the findings into one of these labels: <span class="pill ready">aiv:review-ready</span>, <span class="pill fix">aiv:needs-fix</span>, <span class="pill warn">aiv:needs-tests</span>, <span class="pill warn">aiv:needs-intent</span>, <span class="pill warn">aiv:needs-issue</span>. <code>aiv triage apply --approve-labels</code> writes them to the PR; nothing is closed, drafted, or merged.<br>
      2) The <code>review-effort</code> gate adds a fast-track / standard / high-effort finding (a finding in the report, not a label). With <code>--label-review-tier</code>, the action can also add <code>aiv:review-none</code> / <code>lite</code> / <code>balanced</code>; that tier text was not stored in this run, so it is not shown.<br>
      3) Committers start from <span class="pill ready">aiv:review-ready</span> and send <span class="pill warn">needs-*</span> PRs back to the author, instead of spending first-pass review finding missing tests, assertion-free tests, or missing verification notes.<br>
      <span class="muted">Labels shown in this report are what AIV would apply. AIV did not touch any {PROJECT} PR during this run.</span>
    </div>
    <h2>Reviewer-Time Sensitivity (Parameterized: plug in your own minutes/PR)</h2>
    <div class="table-wrap"><table><thead><tr><th>Scope (Human closed-unmerged PRs flagged at open time)</th><th>PRs</th><th>@ 5 min/PR</th><th>@ 10 min/PR</th><th>@ 15 min/PR</th></tr></thead><tbody>
      <tr><td>Hard-blocked (<span class="pill fix">aiv:needs-fix</span>)</td><td>{len(flagged_closed_hard):,}</td><td>{len(flagged_closed_hard)*5/60:.1f} hrs</td><td>{len(flagged_closed_hard)*10/60:.1f} hrs</td><td>{len(flagged_closed_hard)*15/60:.1f} hrs</td></tr>
      <tr><td>All not-review-ready (<span class="pill fix">needs-fix</span> / <span class="pill warn">needs-tests</span> / <span class="pill warn">needs-intent</span> / <span class="pill warn">needs-issue</span>)</td><td>{len(flagged_closed_not_ready):,}</td><td>{len(flagged_closed_not_ready)*5/60:.1f} hrs</td><td>{len(flagged_closed_not_ready)*10/60:.1f} hrs</td><td>{len(flagged_closed_not_ready)*15/60:.1f} hrs</td></tr>
    </tbody></table></div>
    <h2>7-Bucket Mutually Exclusive Waterfall</h2>
    <div class="table-wrap"><table><thead><tr><th>Bucket</th><th>Merged</th><th>Closed unmerged</th><th>Open</th><th>Median merge</th><th>Median close</th><th>Sample PRs</th></tr></thead><tbody>{wf_html_rows}</tbody></table></div>
    <h2>Readiness Labels (Human Scored PRs)</h2>
    <div class="table-wrap"><table><thead><tr><th>AIV Label</th><th>Merged</th><th>Closed unmerged</th><th>Open</th></tr></thead><tbody>{ready_html_rows}</tbody></table></div>
    <h2>Why Some PRs Were Not Scored</h2>
    <p class="muted">Every PR in the window is a row. A row is unscored when the harness could not rebuild the change, and an error when the run did not finish. Each row keeps its reason in {csv_links} and the All PRs Explorer.</p>
    <div class="table-wrap"><table><thead><tr><th>Reason</th><th>Meaning</th><th>PRs</th><th>Sample PRs</th></tr></thead><tbody>{unscored_html or '<tr><td colspan="4" class="muted">None</td></tr>'}</tbody></table></div>
    <h2>Bulk External Authors (5+ Scored PRs)</h2>
    <div class="table-wrap"><table><thead><tr><th>Author</th><th>Scored PRs</th><th>Merged</th><th>Closed unmerged</th><th>Blocked</th><th>Review-ready</th></tr></thead><tbody>{bulk_html_rows or '<tr><td colspan="6" class="muted">None yet</td></tr>'}</tbody></table></div>
  </section>

  <section class="panel" id="p-graphs" role="tabpanel" aria-labelledby="tab-graphs">
    <h2>Charts and distributions</h2>
    <div class="callout">Every chart is computed from <code>results/rows.jsonl</code> (AIV JSON output per PR) and <code>index.json</code> (GitHub PR metadata). Hover a bar for exact counts. Charts cover the PRs scored so far.</div>
    <div class="chart"><h3>Readiness label rate by PR outcome (human PRs)</h3><p class="muted">If AIV signal is useful, needs-* labels should be more common on closed-unmerged PRs than on merged PRs.</p>{chart_ready}</div>
    <div class="chart"><h3>AIV verdict by PR outcome (all PRs)</h3><p class="muted"><span style="color:{C_PASS}">■</span> passed <span style="color:{C_BLOCK}">■</span> blocked <span style="color:{C_SKIP}">■</span> unscored <span style="color:{C_GREY}">■</span> error</p>{chart_status}</div>
    <div class="chart"><h3>Monthly trend (human PRs by created month)</h3>{chart_month}</div>
    <div class="chart"><h3>7-bucket waterfall by outcome</h3><p class="muted"><span style="color:{C_MERGED}">■</span> merged <span style="color:{C_CLOSED}">■</span> closed unmerged <span style="color:{C_OPEN}">■</span> open</p>{chart_wf}</div>
    <div class="chart"><h3>Median days a PR stayed open before it was closed without merge</h3><p class="muted">From GitHub created_at and closed_at. Shows how long low-readiness PRs sat in the queue.</p>{chart_latency}</div>
    <div class="chart"><h3>All 23 gates: PRs with a finding (scored PRs)</h3><p class="muted"><span style="color:{C_BLOCK}">■</span> blocked <span style="color:{C_ADV}">■</span> advisory finding <span style="color:{C_SKIP}">■</span> skipped. Scale = all scored PRs. Gates with no bar ran and found nothing.</p>{chart_gates}</div>
    <div class="chart"><h3>Hard findings by rule</h3>{chart_hard}</div>
    <div class="chart"><h3>Top advisory findings (human PRs)</h3>{chart_adv}</div>
  </section>

  <section class="panel" id="p-blocked" role="tabpanel" aria-labelledby="tab-blocked"><h2>Hard Blocks</h2><div class="controls"><input id="q-blocked" aria-label="Filter hard-blocked PRs" placeholder="Filter PR #, title, author, rule..."><select id="o-blocked" aria-label="Filter hard-blocked PRs by outcome"><option value="">All outcomes</option><option value="closed_unmerged">closed_unmerged</option><option value="open">open</option><option value="merged">merged (audit)</option></select></div><div id="t-blocked"></div></section>
  <section class="panel" id="p-tests" role="tabpanel" aria-labelledby="tab-tests"><h2>Missing Tests</h2><div class="controls"><input id="q-tests" aria-label="Filter PRs missing tests" placeholder="Filter PR #, title, author..."><select id="o-tests" aria-label="Filter PRs missing tests by outcome"><option value="">All outcomes</option><option value="closed_unmerged">closed_unmerged</option><option value="open">open</option><option value="merged">merged</option></select></div><div id="t-tests"></div></section>
  <section class="panel" id="p-intent" role="tabpanel" aria-labelledby="tab-intent"><h2>Missing Intent</h2><div class="controls"><input id="q-intent" aria-label="Filter PRs missing intent" placeholder="Filter PR #, title, author..."><select id="o-intent" aria-label="Filter PRs missing intent by outcome"><option value="">All outcomes</option><option value="closed_unmerged">closed_unmerged</option><option value="open">open</option><option value="merged">merged</option></select></div><div id="t-intent"></div></section>
  <section class="panel" id="p-smells" role="tabpanel" aria-labelledby="tab-smells"><h2>Smells &amp; High-Effort</h2><div class="controls"><input id="q-smells" aria-label="Filter smells and high-effort PRs" placeholder="Filter PR #, title, author..."><select id="o-smells" aria-label="Filter smells and high-effort PRs by outcome"><option value="">All outcomes</option><option value="closed_unmerged">closed_unmerged</option><option value="open">open</option><option value="merged">merged</option></select></div><div id="t-smells"></div></section>
  <section class="panel" id="p-ready" role="tabpanel" aria-labelledby="tab-ready"><h2>Review-Ready</h2><div class="controls"><input id="q-ready" aria-label="Filter review-ready PRs" placeholder="Filter PR #, title, author..."><select id="o-ready" aria-label="Filter review-ready PRs by outcome"><option value="">All outcomes</option><option value="merged">merged</option><option value="open">open</option><option value="closed_unmerged">closed_unmerged</option></select></div><div id="t-ready"></div></section>
  <section class="panel" id="p-all" role="tabpanel" aria-labelledby="tab-all"><h2>All PRs Explorer</h2><div class="controls"><input id="q-all" aria-label="Search all PRs" placeholder="Search PR #, title, author, label, rule..."><select id="o-all" aria-label="Filter all PRs by outcome"><option value="">All outcomes</option><option value="merged">merged</option><option value="closed_unmerged">closed_unmerged</option><option value="open">open</option></select><select id="s-all" aria-label="Filter all PRs by status"><option value="">All statuses</option><option value="blocked">blocked</option><option value="passed">passed</option><option value="unscored">unscored</option><option value="error">error</option></select></div><div id="t-all"></div></section>
</main>
<script>
const S = {strings_json};
const PR_URL = {json.dumps(f"https://github.com/{REPO}/pull/")};
const DATA = {packed_json}.map(x => ({{n: x[0], u: PR_URL + x[0], o: S[x[1]], s: S[x[2]], a: S[x[3]], bot: x[4] === 1,
  b: S[x[5]], l: x[6].map(i => S[i]), br: x[7].map(i => S[i]), ar: x[8].map(i => S[i]), f: x[9].map(i => S[i]),
  v: S[x[10]], t: x[11]}}));
const esc = s => String(s||'').replace(/[&<>"]/g, c => ({{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}}[c]));
const pill = l => '<span class="pill '+(l==='aiv:needs-fix'?'fix':l==='aiv:review-ready'?'ready':l.startsWith('aiv:needs-')?'warn':'')+'">'+esc(l)+'</span>';

const subsets = {{
  blocked: DATA.filter(r => r.s === 'blocked'),
  tests: DATA.filter(r => !r.bot && r.l.includes('aiv:needs-tests')),
  intent: DATA.filter(r => !r.bot && r.l.includes('aiv:needs-intent')),
  smells: DATA.filter(r => !r.bot && (r.b.startsWith('3.') || r.b.startsWith('4.'))),
  ready: DATA.filter(r => !r.bot && r.l.includes('aiv:review-ready')),
  all: DATA
}};
for (const k of Object.keys(subsets)) document.getElementById('c-'+k).textContent = subsets[k].length.toLocaleString();

function renderTable(key) {{
  const q = (document.getElementById('q-'+key)?.value || '').toLowerCase();
  const o = document.getElementById('o-'+key)?.value || '';
  const st = document.getElementById('s-'+key)?.value || '';
  const list = subsets[key].filter(r => {{
    if (o && r.o !== o) return false;
    if (st && r.s !== st) return false;
    if (q) {{
      const hay = (r.n+' '+r.t+' '+r.a+' '+r.l.join(' ')+' '+r.f.join(' ')+' '+r.br.join(' ')+' '+r.ar.join(' ')).toLowerCase();
      if (!hay.includes(q)) return false;
    }}
    return true;
  }});
  const shown = list.slice(0, 300);
  const rowsHtml = shown.map(r =>
    '<tr>'+
    '<td><a href="'+esc(r.u)+'" target="_blank">#'+r.n+'</a></td>'+
    '<td><span class="badge '+esc(r.o)+'">'+esc(r.o)+'</span></td>'+
    '<td>'+esc(r.a)+(r.bot?' <span class="muted">(bot)</span>':'')+'</td>'+
    '<td>'+r.l.map(pill).join('')+'</td>'+
    '<td>'+r.f.map(x=>'<div>• '+esc(x)+'</div>').join('')+(r.v?'<div class="muted" style="margin-top:3px">'+esc(r.v)+'</div>':'')+'</td>'+
    '<td>'+esc(r.t)+'</td>'+
    '</tr>'
  ).join('');
  document.getElementById('t-'+key).innerHTML =
    '<div class="muted" style="margin-bottom:6px">Showing '+shown.length+' of '+list.length.toLocaleString()+' PRs (use search/filter to narrow)</div>'+
    '<div class="table-wrap"><table><thead><tr><th>PR</th><th>Outcome</th><th>Author</th><th>AIV Labels Added</th><th>What AIV Found (click PR to verify)</th><th>Title</th></tr></thead><tbody>'+
    (rowsHtml || '<tr><td colspan="6" class="muted">No matching PRs</td></tr>')+'</tbody></table></div>';
}}

function showTab(t) {{
  const btn = document.querySelector('#tabs button[data-tab="'+t+'"]');
  if (!btn) return;
  document.querySelectorAll('#tabs button').forEach(b => {{ b.classList.remove('active'); b.setAttribute('aria-selected', 'false'); }});
  document.querySelectorAll('.panel').forEach(p => p.classList.remove('active'));
  btn.classList.add('active');
  btn.setAttribute('aria-selected', 'true');
  document.getElementById('p-'+t).classList.add('active');
  if (t !== 'summary' && t !== 'overview' && t !== 'graphs') renderTable(t);
}}
const tabButtons = Array.from(document.querySelectorAll('#tabs button'));
tabButtons.forEach((btn, idx) => {{
  btn.addEventListener('click', () => {{
    history.replaceState(null, '', '#'+btn.dataset.tab);
    showTab(btn.dataset.tab);
  }});
  btn.addEventListener('keydown', e => {{
    let next = -1;
    if (e.key === 'ArrowRight') next = (idx + 1) % tabButtons.length;
    else if (e.key === 'ArrowLeft') next = (idx - 1 + tabButtons.length) % tabButtons.length;
    else if (e.key === 'Home') next = 0;
    else if (e.key === 'End') next = tabButtons.length - 1;
    if (next >= 0) {{
      e.preventDefault();
      const target = tabButtons[next];
      target.focus();
      history.replaceState(null, '', '#'+target.dataset.tab);
      showTab(target.dataset.tab);
    }}
  }});
}});
if (location.hash) showTab(location.hash.slice(1));
if (['localhost', '127.0.0.1'].includes(location.hostname)) {{
  let busy = false;
  document.addEventListener('focusin', e => {{ if (e.target.matches('input,select')) busy = true; }});
  document.addEventListener('focusout', () => {{ busy = false; }});
  let left = 90;
  setInterval(() => {{
    left -= 1;
    const el = document.getElementById('live');
    if (el) el.textContent = busy ? 'live: paused while you search' : 'live: refreshing in ' + left + 's';
    if (left <= 0) {{ if (busy) {{ left = 30; }} else {{ location.reload(); }} }}
  }}, 1000);
}}
for (const k of ['blocked','tests','intent','smells','ready','all']) {{
  document.getElementById('q-'+k)?.addEventListener('input', () => renderTable(k));
  document.getElementById('o-'+k)?.addEventListener('change', () => renderTable(k));
  document.getElementById('s-'+k)?.addEventListener('change', () => renderTable(k));
}}
</script></body></html>""",
        encoding="utf-8",
    )
    print(f"Wrote {REPORT_MD}, {REPORT_HTML}, {PROOF_JSON}, and {', '.join(csv_names)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
