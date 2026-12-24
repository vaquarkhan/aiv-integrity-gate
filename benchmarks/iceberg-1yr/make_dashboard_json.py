#!/usr/bin/env python3
"""Write docs/dashboard/iceberg-1yr.json from the Iceberg benchmark rows.

One dashboard run per scored PR (passed or blocked). Unscored and error rows are counted in the
description but are not runs, because AIV produced no verdict for them.

    python benchmarks/iceberg-1yr/make_dashboard_json.py --rows results/rows.jsonl --cli "aiv-cli 3.0.4"
"""
import argparse
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def build(rows, cli):
    status = Counter(r["status"] for r in rows)
    scored = sorted((r for r in rows if r["status"] in ("passed", "blocked")),
                    key=lambda r: r["created_at"], reverse=True)
    description = (
        f"Apache Iceberg 1-year 23-gate benchmark ({cli}): {len(rows):,} PRs in the window, "
        f"{len(scored):,} scored ({status['passed']:,} passed, {status['blocked']:,} blocked). "
        f"{status['unscored']:,} unscored and {status['error']:,} errors have no verdict and are not plotted."
    )
    runs = [{
        "timestamp": r["created_at"],
        "branch": f"PR #{r['number']}",
        "commit": r["outcome"],
        "overall_pass": r["status"] == "passed",
        "duration_ms": r["elapsed_ms"],
        "url": r["html_url"],
        "gates": [{"id": "23-gates", "passed": r["status"] == "passed"}],
    } for r in scored]
    return {"schema_version": 1, "description": description, "runs": runs}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--rows", type=Path, required=True)
    parser.add_argument("--cli", required=True, help='label for the scoring build, e.g. "aiv-cli 3.0.4"')
    parser.add_argument("--output", type=Path, default=ROOT / "docs" / "dashboard" / "iceberg-1yr.json")
    args = parser.parse_args(argv)
    rows = [json.loads(line) for line in args.rows.read_text(encoding="utf-8").splitlines() if line.strip()]
    data = build(rows, args.cli)
    args.output.write_text(json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
    print(data["description"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
