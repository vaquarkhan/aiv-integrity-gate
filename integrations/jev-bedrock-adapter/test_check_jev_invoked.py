import json
from pathlib import Path

import check_jev_invoked as c

ROOT = Path(__file__).resolve().parents[2]

ANSWERED = {
    "external_inputs": ["decision-model"],
    "gates": [{"id": "jev", "message": "model jev-bedrock, report_at 0.75\ndesign_risk: P(yes)=0.10"}],
}


def test_one_request_with_an_answer_passes():
    assert c.check({"calls": 3}, {"calls": 4}, ANSWERED) == []


def test_no_request_fails():
    errors = c.check({"calls": 3}, {"calls": 3}, ANSWERED)
    assert errors == ["expected exactly one JEV adapter request, saw 0 (calls 3 -> 3)"]


def test_extra_requests_fail():
    assert "saw 2" in c.check({"calls": 0}, {"calls": 2}, ANSWERED)[0]


def test_missing_call_counts_fail():
    assert c.check({}, {"calls": 1}, ANSWERED) == ["adapter /stats has no integer 'calls' count"]


def test_disabled_jev_gate_fails():
    receipt = {"external_inputs": [], "gates": []}
    assert c.check({"calls": 0}, {"calls": 1}, receipt) == [
        "the JEV policy did not enable the jev gate (no decision-model external input)",
        "the receipt has no jev gate result",
    ]


def test_skipped_jev_fails():
    receipt = {"external_inputs": ["decision-model"],
               "gates": [{"id": "jev", "message": "SKIPPED jev: HTTP 502 from http://127.0.0.1:8787"}]}
    assert c.check({"calls": 0}, {"calls": 1}, receipt) == [
        "jev did not answer: SKIPPED jev: HTTP 502 from http://127.0.0.1:8787"]


def test_verify_error_fails():
    errors = c.check({"calls": 0}, {"calls": 0}, {"error": "trusted policy unavailable"})
    assert errors[-1] == "aiv verify failed: trusted policy unavailable"


def test_main_reads_files(tmp_path, capsys):
    paths = []
    for name, doc in (("before", {"calls": 1}), ("after", {"calls": 2}), ("receipt", ANSWERED)):
        p = tmp_path / f"{name}.json"
        p.write_text(json.dumps(doc), encoding="utf-8")
        paths.append(str(p))
    assert c.main(["check", *paths]) == 0
    assert "calls 1 -> 2" in capsys.readouterr().out
    assert c.main(["check", paths[0], paths[0], str(tmp_path / "missing.json")]) == 1
    assert c.main(["check"]) == 2


def test_workflow_runs_jev_policy_and_checks_stats():
    wf = (ROOT / ".github" / "workflows" / "jev-bedrock-review.yml").read_text(encoding="utf-8")
    assert ".github/aiv-jev/config.yaml" in wf
    assert "--require-trusted-policy" in wf
    assert "check_jev_invoked.py" in wf
    assert "jev-stats-after.json" in wf
