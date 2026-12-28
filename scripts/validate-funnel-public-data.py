"""Validate public frozen-funnel JSON and repository-history reconciliation."""
from pathlib import Path
import json

root = Path(__file__).resolve().parents[1]
data = root / "docs" / "data"
headline = json.loads((data / "funnel-100-latest.json").read_text(encoding="utf-8"))
history = json.loads((data / "funnel-100-repositories.json").read_text(encoding="utf-8"))
manifest = json.loads((data / "funnel-100-replay-manifest.json").read_text(encoding="utf-8"))

assert headline["sample"]["prs"] == 100
assert headline["sample"]["repositories"] == 30
assert sum(headline["aiv"]["dispositions"].values()) == 100
assert (
    headline["aiv"]["hidden_findings"]
    + headline["aiv"]["ticket_capped_findings"]
    + headline["aiv"]["visible_findings"]
    + headline["aiv"]["hard_findings"]
    == headline["aiv"]["raw_findings"]
)
repositories = history["repositories"]
assert len(repositories) == 30
assert sum(item["prs"] for item in repositories) == 100
assert sum(item["non_normal"] for item in repositories) == headline["aiv"]["routed_outside_normal"]
assert sum(item["fully_checked"] for item in repositories) == headline["coverage"]["fully_checked"]
assert sum(item["raw_findings"] for item in repositories) == headline["aiv"]["raw_findings"]
assert sum(item["visible_findings"] for item in repositories) == headline["aiv"]["visible_findings"]
assert len(manifest["pull_requests"]) == 100
assert len(manifest["enabled_gate_ids"]) == 23
assert len(manifest["study_jar_sha256"]) == 64
assert all(item["repository"] and item["number"] for item in manifest["pull_requests"])
git_ranges = [item for item in manifest["pull_requests"] if item["materialization"] == "git-range"]
fixtures = [item for item in manifest["pull_requests"] if item["materialization"] == "frozen-fixture"]
assert len(git_ranges) == 85
assert len(fixtures) == 15
assert all(item["head_sha"] and item["merge_base"] for item in git_ranges)
assert all(item["head_sha"] is None and item["merge_base"] is None for item in fixtures)
print("Funnel public-data validation OK: 100 PRs, 30 repositories, 23 gates")
