"""Unit tests for the gate classification in scripts/e2e-cli-regression.py."""
from __future__ import annotations

import importlib.util
from pathlib import Path

_SPEC = importlib.util.spec_from_file_location(
    "e2e_cli_regression", Path(__file__).with_name("e2e-cli-regression.py"))
e2e = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(e2e)

REPORT = {
    "gates": [
        {"id": "invariant", "passed": False, "blocks_ci": True},
        {"id": "test-adequacy", "passed": False, "blocks_ci": False},
        {"id": "syntax", "passed": True, "blocks_ci": True},
        {"id": "design", "passed": True, "blocks_ci": False},
        {"gate_id": "legacy", "passed": False, "blocks_ci": True},
        {"id": "no-flag", "passed": False},
    ]
}


def test_only_failed_gates_that_block_ci_are_blocking():
    assert e2e.blocking_gates(REPORT) == {"invariant", "legacy"}


def test_failed_advisory_gates_are_advisory_not_blocking():
    assert e2e.advisory_gates(REPORT) == {"test-adequacy", "no-flag"}
    assert "test-adequacy" not in e2e.blocking_gates(REPORT)


def test_empty_report_has_no_gates():
    assert e2e.blocking_gates({}) == set()
    assert e2e.advisory_gates({}) == set()


def test_fixture_config_puts_severity_beside_id():
    lines = e2e.BASE_CONFIG.splitlines()
    i = lines.index("  - id: test-adequacy")
    assert lines[i + 2] == "    severity: fail"
    assert "      severity: fail" not in lines
    warn = next(f for f in e2e.FIXTURES if f["name"] == "assertion-free-test-advises-at-severity-warn")
    assert "    severity: warn" in warn["config"].splitlines()
