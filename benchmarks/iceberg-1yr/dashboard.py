#!/usr/bin/env python3
"""Live local dashboard for the Iceberg 1-year run.

  /          live proof report (results/report.html), rebuilt from rows.jsonl every REBUILD_SECONDS
  /progress  run progress page (refreshes every 10 seconds)
  /api/status JSON progress

Stdlib only. Reads results; never touches GitHub.
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import threading
import time
from collections import Counter
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
HERE = Path(os.environ.get("AIV_BENCH_DIR") or SCRIPTS).resolve()
ROWS = HERE / "results" / "rows.jsonl"
PRS = HERE / "prs"
INDEX = HERE / "index.json"
PORT = int(os.environ.get("AIV_DASH_PORT", "8765"))
REPORT_HTML = HERE / "results" / "report.html"
REBUILD_SECONDS = int(os.environ.get("AIV_REPORT_REBUILD_SECONDS", "90"))


def rebuild_loop() -> None:
    while True:
        try:
            subprocess.run([sys.executable, str(SCRIPTS / "make_report.py")], capture_output=True, timeout=600)
        except Exception as e:  # keep serving the last good report
            print(f"report rebuild failed: {e}", flush=True)
        time.sleep(REBUILD_SECONDS)

GATES_23 = [
    ("syntax", "fail"),
    ("invariant", "fail"),
    ("dependency", "fail"),
    ("package-existence", "warn"),
    ("test-adequacy", "fail"),
    ("design", "warn"),
    ("density", "warn"),
    ("cohesion", "warn"),
    ("duplication", "warn"),
    ("security", "fail"),
    ("deadcode", "warn"),
    ("build-smell", "warn"),
    ("tangled-change", "warn"),
    ("review-effort", "warn"),
    ("change-category", "warn"),
    ("review-routing", "warn"),
    ("change-policy", "warn"),
    ("pr-metadata", "warn"),
    ("doc-integrity", "warn"),
    ("license-header", "warn"),
    ("rules", "warn"),
    ("external", "warn"),
    ("jev", "warn"),
]

PAGE = """<!doctype html><html><head><meta charset="utf-8"><title>AIV benchmark run (23 gates)</title>
<style>
body{font-family:Segoe UI,Arial,sans-serif;margin:24px;background:#0f1115;color:#e6e6e6}
h1{font-size:20px;margin:0 0 4px} h2{font-size:15px;margin:22px 0 8px}
.sub{color:#8b93a1;font-size:13px;margin-bottom:18px}
.grid{display:grid;grid-template-columns:repeat(4,1fr);gap:12px;margin-bottom:18px}
.card{background:#171a21;border:1px solid #262b36;border-radius:8px;padding:14px}
.card .n{font-size:26px;font-weight:600} .card .l{color:#8b93a1;font-size:12px;margin-top:2px}
.bar{height:12px;background:#262b36;border-radius:6px;overflow:hidden;margin:6px 0 18px}
.bar div{height:100%;background:#4caf7a;transition:width .5s}
table{border-collapse:collapse;width:100%;font-size:13px}
th,td{text-align:left;padding:6px 8px;border-bottom:1px solid #262b36}
th{color:#8b93a1;font-weight:500} .blk{color:#ff7b72} .ok{color:#4caf7a} .warn{color:#e3b341} .muted{color:#8b93a1}
a{color:#79c0ff}
</style></head><body>
<h1>AIV benchmark run (all 23 gates)</h1>
<div class="sub" id="ts">loading...</div>
<div class="grid" id="cards"></div>
<div>Scored progress</div><div class="bar"><div id="bar" style="width:0%"></div></div>
<h2>All 23 gates</h2>
<table><thead><tr><th>#</th><th>Gate</th><th>Policy</th><th>Blocked</th><th>Advisory</th><th>Skipped</th><th>Clean</th></tr></thead><tbody id="gates"></tbody></table>
<h2>Hard blocks so far</h2>
<table><thead><tr><th>PR</th><th>Outcome</th><th>Rule</th><th>Title</th></tr></thead><tbody id="blocks"></tbody></table>
<h2>Top advisory rules</h2>
<table><thead><tr><th>Rule</th><th>PRs</th></tr></thead><tbody id="adv"></tbody></table>
<script>
async function tick(){
  try{
    const r = await fetch('/api/status'); const d = await r.json();
    document.getElementById('ts').textContent = 'updated ' + d.updated + ' | fetch ' + (d.fetch_alive?'running':'stopped') + ' | scoring ' + (d.score_alive?'running':'stopped');
    const c = [
      ['Fetched', d.fetched + ' / ' + d.window_total],
      ['Scored', d.scored + ' / ' + d.fetched],
      ['Passed', d.status.passed||0],
      ['Blocked', d.status.blocked||0],
      ['Unscored', d.status.unscored||0],
      ['Errors', d.status.error||0],
      ['Merged scored', d.outcome.merged||0],
      ['Closed unmerged / open', (d.outcome.closed_unmerged||0)+' / '+(d.outcome.open||0)]
    ];
    document.getElementById('cards').innerHTML = c.map(x=>'<div class="card"><div class="n">'+x[1]+'</div><div class="l">'+x[0]+'</div></div>').join('');
    document.getElementById('bar').style.width = (d.window_total? (100*d.scored/d.window_total):0).toFixed(1)+'%';
    document.getElementById('gates').innerHTML = d.gates.map((g,i)=>
      '<tr><td class="muted">'+(i+1)+'</td><td><code>'+g.id+'</code></td><td class="'+(g.severity==='fail'?'blk':'muted')+'">'+g.severity+'</td>'+
      '<td class="'+(g.blocked?'blk':'muted')+'">'+g.blocked+'</td>'+
      '<td class="'+(g.advisory?'warn':'muted')+'">'+g.advisory+'</td>'+
      '<td class="muted">'+g.skipped+'</td>'+
      '<td class="ok">'+g.clean+'</td></tr>'
    ).join('');
    document.getElementById('blocks').innerHTML = d.blocked.map(b=>'<tr><td><a href="'+b.url+'" target="_blank">#'+b.number+'</a></td><td>'+b.outcome+'</td><td class="blk">'+b.rules+'</td><td>'+b.title+'</td></tr>').join('') || '<tr><td colspan="4">none yet</td></tr>';
    document.getElementById('adv').innerHTML = d.advisory.map(a=>'<tr><td><code>'+a[0]+'</code></td><td>'+a[1]+'</td></tr>').join('');
  }catch(e){ document.getElementById('ts').textContent = 'lost connection: ' + e; }
}
tick(); setInterval(tick, 10000);
</script></body></html>"""


def pr_alive(pattern: str) -> bool:
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command",
             f"(Get-CimInstance Win32_Process | Where-Object {{ $_.CommandLine -like '*{pattern}*' }} | Measure-Object).Count"],
            capture_output=True, text=True, timeout=20,
        )
        return int((out.stdout or "0").strip() or 0) > 0
    except Exception:
        return False


def status() -> dict:
    rows = []
    if ROWS.is_file():
        for line in ROWS.read_text(encoding="utf-8").splitlines():
            if line.strip():
                try:
                    rows.append(json.loads(line))
                except json.JSONDecodeError:
                    pass
    window_total = 0
    if INDEX.is_file():
        window_total = len(json.loads(INDEX.read_text(encoding="utf-8")))
    fetched = len(list(PRS.glob("*.json"))) if PRS.is_dir() else 0
    status_c = Counter(r["status"] for r in rows)
    scored_rows = [r for r in rows if r["status"] in ("passed", "blocked")]
    outcome_c = Counter(r["outcome"] for r in scored_rows)

    g_blk = Counter()
    g_adv = Counter()
    g_skp = Counter()
    for r in scored_rows:
        for g in set(r.get("blocking_gates") or []):
            g_blk[g] += 1
        for g in set(r.get("advisory_gates") or []):
            g_adv[g] += 1
        for g in set(r.get("skipped_gates") or []):
            g_skp[g] += 1

    total_scored = len(scored_rows)
    gates = []
    for gid, sev in GATES_23:
        b = g_blk[gid]
        a = g_adv[gid]
        s = g_skp[gid]
        clean = max(0, total_scored - b - a - s)
        gates.append({"id": gid, "severity": sev, "blocked": b, "advisory": a, "skipped": s, "clean": clean})

    blocked = [
        {"number": r["number"], "outcome": r["outcome"], "title": (r.get("title") or "")[:90],
         "url": r.get("html_url", ""), "rules": ", ".join(r.get("blocking_rules") or [])}
        for r in sorted(rows, key=lambda r: -r["number"]) if r["status"] == "blocked"
    ][:50]
    adv = Counter(rule for r in scored_rows for rule in set(r.get("advisory_rules") or []))
    return {
        "updated": time.strftime("%H:%M:%S"),
        "window_total": window_total,
        "fetched": fetched,
        "scored": len(rows),
        "status": dict(status_c),
        "outcome": dict(outcome_c),
        "gates": gates,
        "blocked": blocked,
        "advisory": adv.most_common(25),
        "fetch_alive": pr_alive("fetch_iceberg_1yr"),
        "score_alive": pr_alive("score_iceberg_1yr"),
    }


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/api/status"):
            body = json.dumps(status()).encode("utf-8")
            ctype = "application/json"
        elif self.path.startswith("/progress"):
            body = PAGE.encode("utf-8")
            ctype = "text/html; charset=utf-8"
        elif REPORT_HTML.is_file():
            body = REPORT_HTML.read_bytes()
            ctype = "text/html; charset=utf-8"
        else:
            body = b"<p>Report is being built. Refresh in a minute.</p>"
            ctype = "text/html; charset=utf-8"
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    threading.Thread(target=rebuild_loop, daemon=True).start()
    print(f"Live report on http://127.0.0.1:{PORT}/ (progress at /progress)", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
