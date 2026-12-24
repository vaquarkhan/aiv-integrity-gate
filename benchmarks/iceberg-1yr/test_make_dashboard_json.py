import json

import make_dashboard_json as mdj


def row(number, status, created, outcome="merged"):
    return {"number": number, "status": status, "created_at": created, "outcome": outcome, "elapsed_ms": 1000 + number,
            "html_url": f"https://github.com/apache/iceberg/pull/{number}"}


def test_only_scored_rows_become_runs_newest_first(tmp_path):
    rows = [row(1, "passed", "2026-01-01T00:00:00Z"), row(2, "blocked", "2026-03-01T00:00:00Z", "closed_unmerged"),
            row(3, "unscored", "2026-02-01T00:00:00Z"), row(4, "error", "2026-02-02T00:00:00Z")]
    src = tmp_path / "rows.jsonl"
    src.write_text("".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
    out = tmp_path / "iceberg-1yr.json"
    assert mdj.main(["--rows", str(src), "--cli", "aiv-cli 9.9.9", "--output", str(out)]) == 0
    data = json.loads(out.read_text(encoding="utf-8"))
    assert [r["branch"] for r in data["runs"]] == ["PR #2", "PR #1"]
    assert data["runs"][0] == {"timestamp": "2026-03-01T00:00:00Z", "branch": "PR #2", "commit": "closed_unmerged",
                               "overall_pass": False, "duration_ms": 1002,
                               "url": "https://github.com/apache/iceberg/pull/2",
                               "gates": [{"id": "23-gates", "passed": False}]}
    assert data["description"] == (
        "Apache Iceberg 1-year 23-gate benchmark (aiv-cli 9.9.9): 4 PRs in the window, 2 scored (1 passed, 1 blocked). "
        "1 unscored and 1 errors have no verdict and are not plotted.")
