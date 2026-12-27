"""Check local release metadata consistency without publishing anything."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parent.parent
pom = (ROOT / "pom.xml").read_text(encoding="utf-8")
action = (ROOT / "action.yml").read_text(encoding="utf-8")
errors = []

if "<groupId>io.github.vaquarkhan</groupId>" not in pom:
    errors.append("pom.xml no longer declares the expected Maven group")
if 'URL="$IN_CENTRAL/io/github/vaquarkhan/aiv-cli/$IN_VERSION/aiv-cli-$IN_VERSION.jar"' not in action:
    errors.append("action.yml Maven Central URL does not match io.github.vaquarkhan:aiv-cli")
if 'verify --capabilities' not in action or '"trusted-policy"' not in action:
    errors.append("action.yml no longer requires the hardened capability handshake")
if not re.search(r"<project\.build\.outputTimestamp>[^<]+</project\.build\.outputTimestamp>", pom):
    errors.append("pom.xml must set project.build.outputTimestamp so GitHub and Maven Central JARs are identical")
if "release-checksum-base" not in action or 'IN_CHECKSUM_BASE/v$IN_VERSION/aiv-cli-$IN_VERSION.jar.sha256' not in action:
    errors.append("action.yml no longer verifies aiv-version downloads against the published release checksum")
if not re.search(r"  skip-label:\n    description:[^\n]*\n    required: false\n    default: ''", action):
    errors.append("action.yml skip-label must be opt-in and default to empty string")
central = (ROOT / ".github" / "workflows" / "publish-maven-central.yml").read_text(encoding="utf-8")
if "versions-maven-plugin" in central and "-DupdateBuildOutputTimestampPolicy=never" not in central:
    errors.append("publish-maven-central.yml must not let versions:set rewrite the build output timestamp")
deployment = (ROOT / "docs" / "DEPLOYMENT.md").read_text(encoding="utf-8")
if "uses: vaquarkhan/aiv-integrity-gate@main" in deployment:
    errors.append("deployment guide still recommends a mutable Action branch")
pinned = re.search(r"pin ([0-9][^ ]*) with `cli-jar-sha256: ([0-9a-f]{64})`", deployment)
if not pinned:
    errors.append("deployment guide no longer states the cli-jar-sha256 of the documented release")
else:
    documented = [ROOT / "README.md", *sorted((ROOT / "docs").rglob("*.md")), *sorted((ROOT / "demos").rglob("*.md"))]
    digest_use = re.compile(r'cli-jar-sha256:\s*"?([0-9a-fA-F]{64})|echo "([0-9a-fA-F]{64})  aiv-cli\.jar"')
    for path in documented:
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            for match in digest_use.finditer(line):
                if (match.group(1) or match.group(2)).lower() != pinned.group(2):
                    errors.append(f"{path.relative_to(ROOT).as_posix()}:{number} pins a different aiv-cli {pinned.group(1)} digest than docs/DEPLOYMENT.md")
source_version = re.search(r"<version>([^<]+)</version>", pom).group(1)
shipped = {}
action_default = re.search(r"  aiv-version:\n    description:[^\n]*\n    required:[^\n]*\n    default: '([^']*)'", action)
triage_pin = re.search(r'^\s+AIV_VERSION: "([^"]*)"', (ROOT / "presets" / "triage" / "aiv-triage-schedule.yml").read_text(encoding="utf-8"), re.M)
docker_pin = re.search(r"^ARG AIV_VERSION=(\S+)", (ROOT / "Dockerfile").read_text(encoding="utf-8"), re.M)
for label, match in (("action.yml aiv-version default", action_default),
                     ("presets/triage/aiv-triage-schedule.yml AIV_VERSION", triage_pin),
                     ("Dockerfile ARG AIV_VERSION", docker_pin)):
    if not match:
        errors.append(f"{label} is missing")
    elif match.group(1).endswith("-SNAPSHOT"):
        errors.append(f"{label} is {match.group(1)}, which is not published to Maven Central")
    else:
        shipped[label] = match.group(1)
if len(set(shipped.values())) > 1:
    errors.append("released version pins disagree: " + ", ".join(f"{k}={v}" for k, v in shipped.items()))
if not source_version.endswith("-SNAPSHOT"):
    for label, value in shipped.items():
        if value != source_version:
            errors.append(f"{label} is {value} but pom.xml is release {source_version}; run scripts/sync-action-version")
maven_config = ROOT / ".mvn" / "maven.config"
if not maven_config.is_file():
    errors.append(".mvn/maven.config is missing; Maven Central 429 retries would fall back to the short resolver default")
else:
    maven_text = maven_config.read_text(encoding="utf-8")
    for prop in (
        "-Daether.connector.http.retryHandler.count=10",
        "-Daether.transport.http.retryHandler.count=10",
    ):
        if prop not in maven_text:
            errors.append(f".mvn/maven.config no longer sets {prop}")
shared_checks = ROOT / ".github" / "workflows" / "checks.yml"
if not shared_checks.is_file():
    errors.append(".github/workflows/checks.yml (the maintained checks) is missing")
for name, job in (("aiv.yml", None), ("release-github.yml", "release"), ("publish-maven-central.yml", "publish")):
    workflow = (ROOT / ".github" / "workflows" / name).read_text(encoding="utf-8")
    if "uses: ./.github/workflows/checks.yml" not in workflow:
        errors.append(f".github/workflows/{name} does not run the maintained checks in checks.yml")
    elif job and not re.search(rf"\n  {job}:\n    needs: checks\n", workflow):
        errors.append(f".github/workflows/{name} job {job} can publish without waiting for checks.yml")
quickstart_path = ROOT / "docs" / "GITHUB-QUICKSTART.md"
if quickstart_path.is_file() and "cli-jar-sha256:" not in quickstart_path.read_text(encoding="utf-8"):
    errors.append("GitHub quickstart example no longer pins cli-jar-sha256")
if not (ROOT / "docs" / "GITHUB-QUICKSTART.md").is_file():
    errors.append("five-minute GitHub quickstart is missing")
if not (ROOT / "docs" / "RELEASE-CANDIDATE.md").is_file():
    errors.append("release candidate handoff is missing")
runbook_path = ROOT / "docs" / "RELEASING.md"
if not runbook_path.is_file():
    errors.append("release runbook docs/RELEASING.md is missing")
else:
    runbook = runbook_path.read_text(encoding="utf-8")
    workflows = ROOT / ".github" / "workflows"
    for name in ("release-github.yml", "publish-maven-central.yml", "publish-image.yml"):
        if not (workflows / name).is_file():
            errors.append(f"release workflow .github/workflows/{name} is missing")
        elif name not in runbook:
            errors.append(f"docs/RELEASING.md does not name the release workflow {name}")
    for secret in sorted(set(re.findall(r"secrets\.([A-Z][A-Z0-9_]*)", central))):
        if secret not in runbook:
            errors.append(f"docs/RELEASING.md does not list the Maven Central secret {secret}")
    for script in ("sync-action-version.sh", "sync-action-version.ps1"):
        if script not in runbook:
            errors.append(f"docs/RELEASING.md does not mention scripts/{script}")

if errors:
    print("Release contract validation failed:")
    print("\n".join(f"  {item}" for item in errors))
    sys.exit(1)

released = next(iter(shipped.values()), "unknown")
print(f"Release contract validation OK: source version {source_version}; Action, preset and image pin {released}; no publish attempted")
