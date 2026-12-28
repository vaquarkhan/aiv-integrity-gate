"""Build the public per-repository benchmark history and replay manifest.

Usage:
  python scripts/build-funnel-repository-history.py --study-dir <13-funnel-100>
"""
from pathlib import Path
from collections import Counter
from statistics import median
import argparse, json, html, math

parser = argparse.ArgumentParser()
parser.add_argument("--study-dir", required=True, type=Path, help="Folder containing FUNNEL-100-AIV-ROWS.json and FUNNEL-100-SELECTION.json")
parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[1], help="AIV repository root")
args = parser.parse_args()
study = args.study_dir.resolve()
repo = args.repo_root.resolve()
rows = json.loads((study / "FUNNEL-100-AIV-ROWS.json").read_text(encoding="utf-8"))
selection = json.loads((study / "FUNNEL-100-SELECTION.json").read_text(encoding="utf-8"))
by_repo = {}
for row in rows:
    by_repo.setdefault(row["repo"], []).append(row)

def percentile(values, p):
    if not values: return None
    values = sorted(values)
    index = (len(values)-1)*p
    lo, hi = math.floor(index), math.ceil(index)
    if lo == hi: return values[lo]
    return values[lo] + (values[hi]-values[lo])*(index-lo)

result=[]
for name in sorted(by_repo, key=str.lower):
    rs=by_repo[name]
    dispositions=Counter(r.get("disposition","UNKNOWN") for r in rs)
    languages=Counter(r.get("primary_language","Unknown") for r in rs)
    runtimes=[r.get("aiv_ms") for r in rs if isinstance(r.get("aiv_ms"),(int,float))]
    record={
        "repository":name,
        "cohort":"Phase 0" if any(r.get("source")=="phase0" for r in rs) else "Agent duplicate/replacement",
        "prs":len(rs),
        "dispositions":dict(dispositions),
        "non_normal":sum(v for k,v in dispositions.items() if k!="NORMAL_REVIEW"),
        "fully_checked":sum(bool(r.get("fully_checked")) for r in rs),
        "raw_findings":sum(int(r.get("raw_findings",0)) for r in rs),
        "visible_findings":sum(len(r.get("visible_findings",[])) for r in rs),
        "closed_without_human_review":sum(bool(r.get("closed_without_human_review")) for r in rs),
        "human_reviewed":sum((r.get("review_evidence") or {}).get("human_reviews",0)>0 for r in rs),
        "runtime_median_ms":round(median(runtimes)) if runtimes else None,
        "runtime_p95_ms":round(percentile(runtimes,.95)) if runtimes else None,
        "primary_languages":dict(languages),
        "pull_requests":[{
            "number":r.get("n"),"title":r.get("title"),"url":r.get("url"),
            "historical_outcome":r.get("outcome") if r.get("source")=="phase0" else "Not collected",
            "source_label":r.get("outcome") if r.get("source")!="phase0" else r.get("selection_stratum"),
            "disposition":r.get("disposition"),"files":r.get("files"),"lines":r.get("lines"),
            "fully_checked":r.get("fully_checked"),"raw_findings":r.get("raw_findings"),
            "visible_findings":len(r.get("visible_findings",[])),"primary_language":r.get("primary_language")
        } for r in rs]
    }
    result.append(record)

out_json=repo/"docs/data/funnel-100-repositories.json"
out_json.write_text(json.dumps({"schema":"aiv-funnel-repository-history/1","repositories":result},indent=2),encoding="utf-8",newline="\n")
row_lookup={(r["repo"],r["n"]):r for r in rows}
gate_ids=["syntax","invariant","dependency","package-existence","test-adequacy","security","design","rules","density","cohesion","duplication","external","doc-integrity","pr-metadata","license-header","jev","review-routing","change-policy","deadcode","build-smell","tangled-change","review-effort","change-category"]
manifest={
    "schema":"aiv-funnel-replay-manifest/1",
    "selection_seed":selection.get("seed"),
    "selection_frozen":selection.get("selection_frozen"),
    "study_jar_sha256":"D5BCEE1F246277D1A2A1FE47694A7088282A87333FDE505EB63EE5C02948A33F",
    "enabled_gate_ids":gate_ids,
    "pull_requests":[]
}
for pr in selection["prs"]:
    run=row_lookup.get((pr["repo"],pr["n"]),{})
    manifest["pull_requests"].append({
        "repository":pr["repo"],"number":pr["n"],"url":pr["url"],"source":pr.get("source"),
        "materialization":"git-range" if pr.get("merge_base") and pr.get("head_sha") else "frozen-fixture",
        "merge_base":pr.get("merge_base"),"head_sha":pr.get("head_sha"),
        "selection_stratum":pr.get("selection_stratum"),"selection_digest":pr.get("selection_digest"),
        "fully_checked":run.get("fully_checked"),"not_checked_count":run.get("not_checked"),
        "disposition":run.get("disposition"),"runtime_ms":run.get("aiv_ms")
    })
manifest_path=repo/"docs/data/funnel-100-replay-manifest.json"
manifest_path.write_text(json.dumps(manifest,indent=2),encoding="utf-8",newline="\n")

def esc(v): return html.escape(str(v if v is not None else ""))
def shown(v): return "Not available" if v is None else esc(v)
def dispositions_text(d):
    labels={"NORMAL_REVIEW":"Normal review","DEEP_REVIEW":"Deep review","WAITING_ON_CI":"Waiting on CI","RETURN_TO_AUTHOR":"Return to author","TRIAGE_POLICY":"Triage policy"}
    return " · ".join(f"{labels.get(k,k.replace('_',' ').title())}: {v}" for k,v in d.items())
def languages_text(d): return ", ".join(f"{k} {v}" for k,v in sorted(d.items(), key=lambda x:(-x[1],x[0])))
blocks=[]
for item in result:
    pr_rows=[]
    for pr in item["pull_requests"]:
        pr_rows.append(f'''<tr><td><a href="{esc(pr['url'])}">#{esc(pr['number'])}</a></td><td>{shown(pr['title'])}</td><td>{esc(pr['primary_language'])}</td><td>{esc(pr['disposition'])}</td><td>{shown(pr['files'])}</td><td>{shown(pr['lines'])}</td><td>{'yes' if pr['fully_checked'] else 'no'}</td><td>{esc(pr['raw_findings'])}</td><td>{esc(pr['visible_findings'])}</td><td>{esc(pr['historical_outcome'])}</td><td>{esc(pr['source_label'])}</td></tr>''')
    blocks.append(f'''<details class="repo-card"><summary><strong>{esc(item['repository'])}</strong><span>{item['prs']} {'PR' if item['prs']==1 else 'PRs'} · {item['non_normal']} non-normal · {item['fully_checked']}/{item['prs']} fully checked</span></summary><div class="repo-body"><div class="repo-kpis"><span><b>{esc(item['cohort'])}</b> cohort</span><span><b>{item['raw_findings']}</b> raw advisories</span><span><b>{item['visible_findings']}</b> visible findings</span><span><b>{item['closed_without_human_review']}</b> closed without review</span><span><b>{item['runtime_median_ms']/1000:.1f}s</b> median runtime</span></div><p><strong>Dispositions:</strong> {esc(dispositions_text(item['dispositions']))}</p><p><strong>Primary languages:</strong> {esc(languages_text(item['primary_languages']))}</p><div class="table-wrap"><table><thead><tr><th>PR</th><th>Title</th><th>Language</th><th>Disposition</th><th>Files</th><th>Lines</th><th>Fully checked</th><th>Raw</th><th>Visible</th><th>Historical outcome</th><th>Source label</th></tr></thead><tbody>{''.join(pr_rows)}</tbody></table></div></div></details>''')
page=f'''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Repository history | AIV benchmark</title><meta name="description" content="Per-repository history for all 100 pull requests and 30 repositories in the frozen AIV study."><link rel="stylesheet" href="../assets/site.css?v=11"><style>.repo-card{{background:#fff;border:1px solid var(--line);border-radius:12px;margin:12px 0;overflow:hidden}}.repo-card summary{{cursor:pointer;display:flex;justify-content:space-between;gap:20px;padding:16px 18px;font-family:var(--font)}}.repo-card summary span{{color:var(--muted)}}.repo-body{{padding:0 18px 18px}}.repo-kpis{{display:flex;flex-wrap:wrap;gap:8px}}.repo-kpis span{{background:#f3f7fa;border:1px solid var(--line);border-radius:999px;padding:6px 10px}}.table-wrap{{overflow:auto}}table{{min-width:1050px}}.bench-nav{{display:flex;gap:8px;flex-wrap:wrap}}.bench-nav a{{padding:7px 11px;border:1px solid var(--line);border-radius:999px}}</style></head><body><script src="../assets/site-nav.js?v=6" data-depth="1" data-page="results"></script><main class="aiv-shell"><p class="aiv-eyebrow">Frozen 100-PR repository history</p><h1>Every selected repository and pull request</h1><p class="aiv-lede">Thirty repositories, 100 frozen pull requests, recorded AIV runs, dispositions, runtime, coverage, evidence counts, language, and historical outcome. Phase 0 rows publish base/head SHAs; the 15 agent examples are identified as frozen fixtures because their source manifest did not persist Git ranges. Expand a repository to inspect every selected PR.</p><nav class="bench-nav" aria-label="Benchmark pages"><a href="index.html">Overview</a><a href="dataset.html">Dataset</a><a href="results.html">Detailed results</a><a href="repositories.html">Repository history</a><a href="limits.html">Limits</a><a href="../data/funnel-100-repositories.json">JSON</a></nav><div class="aiv-callout navy"><strong>Interpretation:</strong> these are selected historical examples, not repository-wide rates. The 15 agent duplicate/replacement repositories show code-shape routing here; the separate queue-fact replay routed all 15 to <code>TRIAGE_POLICY</code>. File and line counts display <em>Not available</em> where the source fixture did not persist them; coverage comes from the recorded AIV run, not from inferring those missing fields.</div>{''.join(blocks)}</main><footer class="site"><p>Per-repository frozen-study history. No live GitHub write is performed.</p></footer></body></html>'''
(repo/"docs/benchmark/repositories.html").write_text(page,encoding="utf-8",newline="\n")
print(out_json)
print(manifest_path)
print(repo/"docs/benchmark/repositories.html")
