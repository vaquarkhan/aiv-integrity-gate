"""Fail the JEV workflow unless the JEV run made exactly one adapter request and JEV answered.

Usage: check_jev_invoked.py <stats-before.json> <stats-after.json> <aiv-verify-receipt.json>

The adapter's GET /stats counts Bedrock requests. A JEV run that never reached the adapter (gate disabled,
missing policy, refused connection) leaves the count unchanged; a SKIPPED jev result means no usable answer.
"""

import json
import sys


def check(before: dict, after: dict, receipt: dict) -> list[str]:
    errors = []
    calls_before = before.get("calls")
    calls_after = after.get("calls")
    if not isinstance(calls_before, int) or not isinstance(calls_after, int):
        errors.append("adapter /stats has no integer 'calls' count")
    elif calls_after != calls_before + 1:
        errors.append(f"expected exactly one JEV adapter request, saw {calls_after - calls_before} "
                      f"(calls {calls_before} -> {calls_after})")
    if receipt.get("error"):
        errors.append(f"aiv verify failed: {receipt['error']}")
        return errors
    if "decision-model" not in (receipt.get("external_inputs") or []):
        errors.append("the JEV policy did not enable the jev gate (no decision-model external input)")
    jev = [g for g in receipt.get("gates") or [] if g.get("id") == "jev"]
    if not jev:
        errors.append("the receipt has no jev gate result")
    elif str(jev[0].get("message") or "").startswith("SKIPPED"):
        errors.append(f"jev did not answer: {jev[0]['message']}")
    return errors


def main(argv: list[str]) -> int:
    if len(argv) != 4:
        print(__doc__.strip().splitlines()[2], file=sys.stderr)
        return 2
    docs = []
    for path in argv[1:]:
        try:
            with open(path, encoding="utf-8") as handle:
                docs.append(json.load(handle))
        except (OSError, ValueError) as e:
            print(f"::error::cannot read {path}: {e}")
            return 1
    errors = check(*docs)
    for error in errors:
        print(f"::error::{error}")
    if not errors:
        print(f"JEV made one adapter request (calls {docs[0]['calls']} -> {docs[1]['calls']}).")
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
