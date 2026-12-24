"""The adapter installs from a fully pinned, hash-locked requirements file."""
from pathlib import Path
import re

HERE = Path(__file__).resolve().parent
REQUIREMENT = re.compile(r"^([A-Za-z0-9][A-Za-z0-9._-]*)==(\S+)")


def entries(path):
    """Return {name: (version, [hashes])} for each requirement in a pip requirements file."""
    text = path.read_text(encoding="utf-8").replace("\\\n", " ")
    found = {}
    for line in text.splitlines():
        line = line.split("#", 1)[0].strip()
        if not line:
            continue
        match = REQUIREMENT.match(line)
        assert match, f"{path.name}: not an exact pin: {line}"
        found[match.group(1).lower()] = (match.group(2), re.findall(r"--hash=sha256:([0-9a-f]{64})", line))
    return found


def test_every_locked_package_is_pinned_with_a_hash():
    locked = entries(HERE / "requirements.lock")
    assert locked
    for name, (_, hashes) in locked.items():
        assert hashes, f"requirements.lock: {name} has no --hash"


def test_lock_matches_the_reviewed_direct_dependencies():
    direct = entries(HERE / "requirements.txt")
    locked = entries(HERE / "requirements.lock")
    for name, (version, _) in direct.items():
        assert name in locked, f"{name} is in requirements.txt but not requirements.lock; regenerate the lock"
        assert locked[name][0] == version, f"{name}: requirements.txt pins {version}, requirements.lock pins {locked[name][0]}"


def test_entries_rejects_a_range(tmp_path):
    loose = tmp_path / "requirements.txt"
    loose.write_text("boto3>=1.0\n", encoding="utf-8")
    try:
        entries(loose)
    except AssertionError as error:
        assert "not an exact pin" in str(error)
    else:
        raise AssertionError("a version range was accepted")
