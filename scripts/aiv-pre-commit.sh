#!/usr/bin/env bash
# AIV pre-commit / local shift-left runner.
# Default: gate only staged changes (index tree vs HEAD). Override with AIV_DIFF_BASE / AIV_DIFF_HEAD.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "${AIV_WORKSPACE:-.}"

VERSION="${AIV_VERSION:-3.0.5}"
JAR="${AIV_CLI_JAR:-}"
EXPECTED_SHA256="$(printf '%s' "${AIV_CLI_JAR_SHA256:-}" | tr 'A-F' 'a-f')"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum < "$1" | cut -d' ' -f1
  else
    shasum -a 256 < "$1" | cut -d' ' -f1
  fi
}

check_sha256() {
  local file="$1" expected="$2" actual
  if [[ ! "$expected" =~ ^[0-9a-f]{64}$ ]]; then
    echo "AIV: expected SHA-256 must be 64 hexadecimal characters (got '$expected')" >&2
    return 1
  fi
  actual="$(sha256_of "$file" | tr 'A-F' 'a-f')"
  if [[ "$actual" != "$expected" ]]; then
    echo "AIV: SHA-256 mismatch for $file (expected $expected, got $actual)" >&2
    return 1
  fi
}
if [[ -z "$JAR" ]]; then
  if [[ -f "./aiv-cli.jar" ]]; then
    JAR="./aiv-cli.jar"
  elif [[ -f "$ROOT/aiv-cli/target/aiv-cli-${VERSION}.jar" ]]; then
    JAR="$ROOT/aiv-cli/target/aiv-cli-${VERSION}.jar"
  else
    CACHE_DIR="${XDG_CACHE_HOME:-${HOME}/.cache}/aiv"
    mkdir -p "$CACHE_DIR"
    JAR="$CACHE_DIR/aiv-cli-${VERSION}.jar"
    if [[ ! -f "$JAR" ]]; then
      URL="https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/${VERSION}/aiv-cli-${VERSION}.jar"
      echo "AIV: downloading CLI $VERSION from Maven Central..."
      curl -fsSL -o "$JAR.part" "$URL"
      DOWNLOAD_SHA256="$EXPECTED_SHA256"
      if [[ -z "$DOWNLOAD_SHA256" ]]; then
        if ! DOWNLOAD_SHA256="$(curl -fsSL "$URL.sha256" | cut -c1-64 | tr 'A-F' 'a-f')"; then
          rm -f "$JAR.part"
          echo "AIV: could not read $URL.sha256; set AIV_CLI_JAR_SHA256 to the expected digest" >&2
          exit 1
        fi
      fi
      if ! check_sha256 "$JAR.part" "$DOWNLOAD_SHA256"; then
        rm -f "$JAR.part"
        exit 1
      fi
      mv "$JAR.part" "$JAR"
    elif [[ -n "$EXPECTED_SHA256" ]]; then
      check_sha256 "$JAR" "$EXPECTED_SHA256" || exit 1
    fi
  fi
fi

if ! command -v java >/dev/null 2>&1; then
  echo "AIV: java not found (need JDK 17+)" >&2
  exit 1
fi

BASE="${AIV_DIFF_BASE:-}"
HEAD_REF="${AIV_DIFF_HEAD:-}"
# pre-push stage: pre-commit passes the pushed range. Gate every commit being pushed, not the index.
if [[ -z "$BASE" && -z "$HEAD_REF" && -n "${PRE_COMMIT_TO_REF:-}" ]]; then
  HEAD_REF="$PRE_COMMIT_TO_REF"
  BASE="${PRE_COMMIT_FROM_REF:-}"
  if [[ -z "$BASE" || "$BASE" =~ ^0+$ ]]; then
    # New branch: compare with where it forked from the remote default branch.
    BASE="$(git merge-base "$(git rev-parse -q --verify origin/HEAD || echo HEAD~1)" "$HEAD_REF" 2>/dev/null || true)"
  fi
  if [[ -z "$BASE" || "$BASE" == "$(git rev-parse "$HEAD_REF")" ]]; then
    echo "AIV: nothing to compare for this push; skipping."
    exit 0
  fi
fi
if [[ -z "$BASE" || -z "$HEAD_REF" ]]; then
  if ! git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    echo "AIV: not a git repo; set AIV_DIFF_BASE and AIV_DIFF_HEAD" >&2
    exit 1
  fi
  if [[ -n "${PRE_COMMIT_FROM_REF:-}" && -n "${PRE_COMMIT_TO_REF:-}" ]]; then
    BASE="$PRE_COMMIT_FROM_REF"
    HEAD_REF="$PRE_COMMIT_TO_REF"
    if [[ "$BASE" =~ ^0+$ ]]; then
      UPSTREAM="$(git rev-parse --abbrev-ref origin/HEAD 2>/dev/null || echo origin/main)"
      BASE="$(git merge-base "$HEAD_REF" "$UPSTREAM")"
    fi
    if git diff --quiet "$BASE" "$HEAD_REF"; then
      echo "AIV: nothing to compare"
      exit 0
    fi
  else
    if git diff --cached --quiet; then
      echo "AIV: no staged changes; skipping."
      exit 0
    fi
    if git rev-parse --verify -q HEAD >/dev/null; then
      BASE="HEAD"
    else
      # First commit: compare the index with the empty tree.
      BASE="$(git commit-tree 4b825dc642cb6eb9a060e54bf8d69288fbee4904 -m "aiv-pre-commit-empty-base")"
    fi
    TREE="$(git write-tree)"
    HEAD_REF="$(git commit-tree "$TREE" -p "$BASE" -m "aiv-pre-commit-index")"
  fi
fi

exec java -jar "$JAR" --quiet --workspace . --diff "$BASE" --head "$HEAD_REF"
