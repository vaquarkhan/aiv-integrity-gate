#!/usr/bin/env python3
"""Re-run one stored PR through the scorer and print the exact findings for chosen rules.

Usage: python debug_pr.py <pr-number> [rule-prefix ...]
"""
from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import score_iceberg_1yr as s  # noqa: E402

made: list[Path] = []
_orig_mkdtemp = tempfile.mkdtemp


def _keep_mkdtemp(*a, **k):
    p = _orig_mkdtemp(*a, **k)
    made.append(Path(p))
    return p


s.tempfile.mkdtemp = _keep_mkdtemp
s.shutil.rmtree = lambda *a, **k: None


def main() -> int:
    num = int(sys.argv[1])
    prefixes = sys.argv[2:] or ["test-adequacy.assertion-free-test", "syntax.parse"]
    row = s.score_one(s.PRS_DIR / f"{num}.json")
    print("status:", row["status"], row.get("reason", ""))
    report = made[-1] / "aiv-report.json"
    if not report.is_file():
        print("no report at", report)
        return 1
    data = json.loads(report.read_text(encoding="utf-8"))
    for gate in data.get("gates") or []:
        for f in gate.get("findings") or []:
            if any((f.get("rule_id") or "").startswith(p) for p in prefixes):
                print(f"{f.get('rule_id')} {f.get('file')}:{f.get('start_line')} {f.get('message')}")
                path = made[-1] / (f.get("file") or "")
                line = int(f.get("start_line") or 1)
                if path.is_file():
                    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
                    print("    | " + "\n    | ".join(lines[max(0, line - 3): line + 14]))
    print("workspace:", made[-1])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
