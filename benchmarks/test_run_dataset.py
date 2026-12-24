"""Tests for benchmarks/run_dataset.py. No network: GitHub and the AIV CLI are faked."""
import datetime as dt
import json
import shutil
import subprocess
from pathlib import Path

import pytest

import run_dataset as rd

REPO_ROOT = Path(__file__).resolve().parent.parent
PLANNED = REPO_ROOT / "demos" / "planned-benchmarks"


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) if not isinstance(data, str) else data, encoding="utf-8")


def tiny_tree(root, merged=2, closed=1):
    total = merged + closed
    write(root / "datasets.json", {
        "schema_version": 1, "tracking_issue": "x", "status": "planned", "target_aiv_release": "3.0.5+",
        "reporting_rule": "separate", "mutation_recall_manifest": "mutation-recall/dataset.json",
        "historical_regression_manifest": "historical-regression/dataset.json",
        "independent_holdout_suites": [{"ecosystem": "python", "label": "Python", "manifest": "python/dataset.json",
                                        "results_dir": "python/results", "total_repos": 1, "total_prs": total}]})
    write(root / "python" / "dataset.json", {
        "schema_version": 1, "ecosystem": "python", "label": "Python", "total_repos": 1, "total_prs": total,
        "target_aiv_release": "3.0.5+", "tracking_issue": "x", "status": "planned",
        "phase0_smoke_prs_per_repo": 2, "phase0_max_error_rate": 0.05, "phase2_pass_sample_per_repo": 1,
        "sampling_window": "12 months", "bot_cap_ratio": 0.15,
        "cohorts": ["human", "dependency_bots", "project_automation", "unknown_or_bot_like"],
        "ground_truth_labels": ["true_positive", "false_positive"], "results_dir": "results",
        "report_path": "results/report.html",
        "repositories": [{"repo": "acme/widgets", "ecosystem": "python", "pr_count": total, "merged": merged,
                          "closed_unmerged": closed, "why": "test"}]})
    write(root / "mutation-recall" / "dataset.json", {
        "schema_version": 1, "tracking_issue": "x", "status": "planned", "results_dir": "results",
        "report_path": "results/report.html", "total_cases": 1000, "metric_name": "mutation_recall",
        "classes": [{"defect_class": "a", "cases": 600}, {"defect_class": "b", "cases": 400}]})
    write(root / "historical-regression" / "dataset.json", {
        "schema_version": 1, "tracking_issue": "x", "role": "historical",
        "datasets": [{"repo": "acme/old", "pr_count": 1200, "role": "historical"}]})
    write(root / "README.md",
          f"## Per-ecosystem holdout folders (1 repos, {total:,} PRs)\n\n"
          f"| `python/` | Python | `acme/widgets` | {total:,} | x |\n"
          "| `mutation-recall/` | seeded | 1,000 cases | x |\n"
          "| `historical-regression/` | old | 1,200 PRs | x |\n")
    return root / "datasets.json"


def edit(path, change):
    data = json.loads(path.read_text(encoding="utf-8"))
    change(data)
    write(path, data)


def test_committed_manifests_are_valid():
    errors, _, manifests = rd.validate(PLANNED / "datasets.json")
    assert errors == []
    assert sum(m["total_prs"] for m in manifests.values()) == 10000


def test_tiny_tree_is_valid(tmp_path):
    assert rd.validate(tiny_tree(tmp_path))[0] == []


@pytest.mark.parametrize("change, expected", [
    (lambda d: d.update(total_prs=4), "total_prs 4 but repositories sum to 3"),
    (lambda d: d["repositories"][0].update(merged=1), "pr_count 3 != merged + closed_unmerged"),
    (lambda d: d.update(extra=1), "unknown key 'extra'"),
    (lambda d: d.update(total_repos="1"), "'total_repos' has the wrong type"),
    (lambda d: d["repositories"][0].update(ecosystem="py"), "ecosystem 'py' is not 'python'"),
    (lambda d: d["repositories"][0].update(repo="widgets"), "repo must be owner/name"),
    (lambda d: d.update(cohorts=["human"]), "cohorts must be exactly"),
    (lambda d: d.update(report_path="elsewhere/report.html"), "report_path must be inside results_dir"),
])
def test_ecosystem_manifest_errors(tmp_path, change, expected):
    index = tiny_tree(tmp_path)
    edit(tmp_path / "python" / "dataset.json", change)
    errors = rd.validate(index)[0]
    assert any(expected in e for e in errors), errors


def test_index_and_suite_counts_must_agree(tmp_path):
    index = tiny_tree(tmp_path)
    edit(index, lambda d: d["independent_holdout_suites"][0].update(total_prs=5))
    errors = rd.validate(index)[0]
    assert any("total_prs is 3 but datasets.json says 5" in e for e in errors), errors


def test_mutation_and_historical_counts(tmp_path):
    index = tiny_tree(tmp_path)
    edit(tmp_path / "mutation-recall" / "dataset.json", lambda d: d.update(total_cases=999))
    edit(tmp_path / "historical-regression" / "dataset.json",
         lambda d: d["datasets"].append({"repo": "acme/widgets", "pr_count": 1, "role": "historical"}))
    errors = rd.validate(index)[0]
    assert any("total_cases 999 but classes sum to 1000" in e for e in errors), errors
    assert any("also appear in the independent holdout" in e for e in errors), errors


def test_readme_counts_must_match(tmp_path):
    index = tiny_tree(tmp_path)
    readme = tmp_path / "README.md"
    readme.write_text(readme.read_text(encoding="utf-8").replace("| 3 |", "| 30 |"), encoding="utf-8")
    errors = rd.validate(index)[0]
    assert any("python/ row does not match" in e for e in errors), errors


def test_month_windows_are_the_twelve_complete_months_before_as_of():
    windows = rd.month_windows(dt.date(2026, 12, 15))
    assert len(windows) == 12
    assert windows[0] == (dt.date(2025, 12, 1), dt.date(2025, 12, 31))
    assert windows[-1] == (dt.date(2026, 11, 1), dt.date(2026, 11, 30))
    assert rd.month_windows(dt.date(2027, 3, 1))[1] == (dt.date(2026, 4, 1), dt.date(2026, 4, 30))


@pytest.mark.parametrize("login, kind, cohort", [
    ("dependabot[bot]", "Bot", "dependency_bots"),
    ("github-actions[bot]", "Bot", "project_automation"),
    ("release-bot", "User", "unknown_or_bot_like"),
    ("alice", "User", "human"),
    ("abbott", "User", "human"),
])
def test_cohort_of(login, kind, cohort):
    assert rd.cohort_of(login, kind) == cohort


def test_select_prs_spreads_across_months_and_caps_bots():
    candidates = [{"number": n, "month": m, "cohort": "human"} for n, m in ((1, "a"), (2, "a"), (3, "a"), (4, "b"))]
    candidates += [{"number": 10 + n, "month": "b", "cohort": "dependency_bots"} for n in range(5)]
    picked = rd.select_prs(candidates, 4, bot_cap=1)
    assert [p["number"] for p in picked] == [1, 2, 4, 10]
    assert sum(p["cohort"] != "human" for p in picked) == 1
    assert len(rd.select_prs(candidates, 50, bot_cap=0)) == 4


class FakeGitHub:
    def __init__(self, root):
        self.root = root
        self.checkouts = []

    def search_prs(self, repo, outcome, first, last, limit):
        if first != dt.date(2026, 1, 1):
            return []
        start = 100 if outcome == "merged" else 200
        return [{"number": start + i, "login": "alice", "user_type": "User"} for i in range(3)][:limit]

    def pull(self, repo, number):
        if number == 201:
            raise RuntimeError("PR not found")
        return {"base": {"sha": "b" * 40}, "head": {"sha": "h" * 40}, "title": "t", "body": "", "user": {"login": "a"}}

    def checkout(self, cache, repo, number, base_sha, head_sha):
        self.checkouts.append(number)
        work = self.root / "work"
        work.mkdir(exist_ok=True)
        return work, "m" * 40


def fake_java(reports):
    def runner(command, **kwargs):
        report = Path(command[command.index("--output-json") + 1])
        number = int(report.stem)
        if number in reports:
            write(report, {"passed": reports[number] == "passed", "fully_checked": True, "gates": [
                {"id": "syntax", "passed": reports[number] != "blocked", "blocks_ci": True},
                {"id": "cohesion", "passed": reports[number] != "advisory", "blocks_ci": False}]})
        return subprocess.CompletedProcess(command, 2, "", "boom")
    return runner


def test_main_runs_scores_summarizes_and_resumes(tmp_path, monkeypatch):
    index = tiny_tree(tmp_path / "m")
    jar = tmp_path / "aiv-cli.jar"
    jar.write_bytes(b"jar")
    monkeypatch.setattr(rd.subprocess, "run", fake_java({100: "passed", 101: "blocked", 200: "advisory"}))
    github = FakeGitHub(tmp_path)
    out = tmp_path / "results"
    args = ["--manifest", str(index), "--jar", str(jar), "--output", str(out), "--as-of", "2027-01-10"]
    assert rd.main(args, github=github) == 0

    rows = [json.loads(l) for l in (out / "python" / "results.jsonl").read_text(encoding="utf-8").splitlines()]
    assert {r["number"]: r["status"] for r in rows} == {100: "passed", 101: "blocked", 200: "advisory"}
    assert rows[1]["blocking_gates"] == ["syntax"] and rows[2]["advisory_gates"] == ["cohesion"]
    summary = json.loads((out / "python" / "summary.json").read_text(encoding="utf-8"))
    assert summary["prs"] == 3 and summary["status"] == {"advisory": 1, "blocked": 1, "passed": 1}
    assert summary["by_outcome"]["closed_unmerged"] == {"advisory": 1}
    assert summary["sample"] == {"acme/widgets": {"requested": 3, "selected": 3}}
    report_html = (out / "python" / "report.html").read_text(encoding="utf-8")
    assert "AIV Benchmark Report: Python (Full holdout)" in report_html
    assert "acme/widgets" in report_html and "No scoring errors recorded." in report_html
    selection = json.loads((out / "python" / "acme__widgets" / "selection.json").read_text(encoding="utf-8"))
    assert [p["number"] for p in selection["prs"]] == [100, 101, 200]
    assert json.loads((out / "run.json").read_text(encoding="utf-8"))["as_of"] == "2027-01-10"

    github.checkouts.clear()
    assert rd.main(args, github=github) == 0
    assert github.checkouts == []


def test_errors_are_rows_and_phase0_fails_above_the_error_rate(tmp_path, monkeypatch, capsys):
    index = tiny_tree(tmp_path / "m", merged=0, closed=2)
    jar = tmp_path / "aiv-cli.jar"
    jar.write_bytes(b"jar")
    monkeypatch.setattr(rd.subprocess, "run", fake_java({}))
    out = tmp_path / "results"
    code = rd.main(["--manifest", str(index), "--jar", str(jar), "--output", str(out), "--as-of", "2027-01-10",
                    "--phase0", "--policy", str(tmp_path / "m" / "python")], github=FakeGitHub(tmp_path))
    assert code == 1
    rows = [json.loads(l) for l in (out / "python" / "phase0.jsonl").read_text(encoding="utf-8").splitlines()]
    assert [r["reason"] for r in rows] == ["cli_rc_2:boom", "PR not found"]
    assert "exceeds 0.05" in capsys.readouterr().out
    assert (tmp_path / "work" / ".aiv" / "dataset.json").is_file()
    p0_html = (out / "python" / "phase0-report.html").read_text(encoding="utf-8")
    assert "Phase 0 smoke" in p0_html and "Errors (2)" in p0_html and "cli_rc_2:boom" in p0_html


def test_phase0_slice_keeps_the_merged_to_closed_ratio():
    prs = [{"number": n, "outcome": "merged"} for n in range(1, 501)]
    prs += [{"number": n, "outcome": "closed_unmerged"} for n in range(501, 751)]
    picked = rd.phase0_slice(prs, {"pr_count": 750, "merged": 500}, 50)
    assert [p["outcome"] for p in picked].count("merged") == 33
    assert [p["outcome"] for p in picked].count("closed_unmerged") == 17
    assert [p["number"] for p in picked] == sorted(p["number"] for p in picked)
    short = rd.phase0_slice(prs[:500] + prs[500:505], {"pr_count": 500, "merged": 350}, 50)
    assert len(short) == 50 and sum(p["outcome"] == "closed_unmerged" for p in short) == 5
    assert rd.phase0_slice([], {"pr_count": 0, "merged": 0}, 50) == []


def test_phase0_summary_ignores_rows_outside_the_slice(tmp_path, monkeypatch):
    index = tiny_tree(tmp_path / "m", merged=0, closed=2)
    jar = tmp_path / "aiv-cli.jar"
    jar.write_bytes(b"jar")
    monkeypatch.setattr(rd.subprocess, "run", fake_java({}))
    out = tmp_path / "results"
    stale = {"repo": "acme/widgets", "number": 999, "outcome": "merged", "cohort": "human", "status": "passed"}
    write(out / "python" / "phase0.jsonl", json.dumps(stale) + "\n")
    rd.main(["--manifest", str(index), "--jar", str(jar), "--output", str(out), "--as-of", "2027-01-10",
             "--phase0", "--policy", str(tmp_path / "m" / "python")], github=FakeGitHub(tmp_path))
    summary = json.loads((out / "python" / "phase0-summary.json").read_text(encoding="utf-8"))
    assert summary["prs"] == 2 and "merged" not in summary["by_outcome"]


def test_phase0_fails_when_the_window_has_no_prs(tmp_path, capsys):
    index = tiny_tree(tmp_path / "m")
    jar = tmp_path / "aiv-cli.jar"
    jar.write_bytes(b"jar")
    out = tmp_path / "results"
    code = rd.main(["--manifest", str(index), "--jar", str(jar), "--output", str(out), "--as-of", "2027-06-01",
                    "--phase0"], github=FakeGitHub(tmp_path))
    assert code == 1
    printed = capsys.readouterr().out
    assert "only 0 of 3 PRs found" in printed and "phase 0 scored no PRs" in printed
    summary = json.loads((out / "python" / "phase0-summary.json").read_text(encoding="utf-8"))
    assert summary["sample"] == {"acme/widgets": {"requested": 3, "selected": 0}}


def test_main_validate_only_and_argument_errors(tmp_path, capsys):
    index = tiny_tree(tmp_path)
    assert rd.main(["--manifest", str(index), "--validate-only"]) == 0
    with pytest.raises(SystemExit):
        rd.main(["--manifest", str(index)])
    with pytest.raises(SystemExit):
        rd.main(["--manifest", str(index), "--jar", str(tmp_path / "missing.jar"), "--output", str(tmp_path)])
    edit(index, lambda d: d.update(status=1))
    assert rd.main(["--manifest", str(index), "--validate-only"]) == 1
    assert "'status' has the wrong type" in capsys.readouterr().out


def test_unknown_ecosystem_is_rejected(tmp_path):
    index = tiny_tree(tmp_path)
    jar = tmp_path / "aiv-cli.jar"
    jar.write_bytes(b"jar")
    with pytest.raises(SystemExit):
        rd.main(["--manifest", str(index), "--jar", str(jar), "--output", str(tmp_path / "o"), "--ecosystem", "cobol"])
