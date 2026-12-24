#!/usr/bin/env bash
# Sets action.yml inputs.aiv-version default to the reactor version from pom.xml (run from repo root or via scripts/).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VER="$(cd "$ROOT" && mvn -q -DforceStdout help:evaluate -Dexpression=project.version -f pom.xml)"
if [[ -z "${VER}" ]]; then
  echo "Could not read project.version from Maven" >&2
  exit 1
fi
if [[ "${VER}" == *-SNAPSHOT ]]; then
  echo "pom.xml is ${VER}, which is not on Maven Central. action.yml, the triage preset and the Dockerfile stay on the last release." >&2
  exit 1
fi
# Replace default under aiv-version (multiline block)
perl -i -0pe "s/(aiv-version:\s*\n\s+description:[^\n]*\n\s+required:[^\n]*\n\s+default: ')[^']*(')/\${1}${VER}\${2}/s" "${ROOT}/action.yml"
echo "action.yml: inputs.aiv-version default set to ${VER}"
perl -i -pe "s/^(\s+AIV_VERSION: \")[^\"]*(\")/\${1}${VER}\${2}/" "${ROOT}/presets/triage/aiv-triage-schedule.yml"
echo "presets/triage/aiv-triage-schedule.yml: AIV_VERSION set to ${VER}"
perl -i -pe "s/^(ARG AIV_VERSION=)\S*/\${1}${VER}/" "${ROOT}/Dockerfile"
echo "Dockerfile: AIV_VERSION set to ${VER}"
