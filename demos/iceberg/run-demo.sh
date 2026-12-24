#!/usr/bin/env bash
# Run the AIV Iceberg demo on Linux/macOS.
#   ./run-demo.sh                       # uses the jar built at aiv-cli/target
#   AIV_JAR=/path/to/aiv-cli.jar ./run-demo.sh
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

version="$(sed -n 's:.*<version>\(.*\)</version>.*:\1:p' "$here/../../pom.xml" | head -n 1)"
jar="${AIV_JAR:-$here/../../aiv-cli/target/aiv-cli-$version.jar}"
if [ ! -f "$jar" ]; then
  echo "AIV jar not found at $jar" >&2
  echo "Build it first:  mvn -pl aiv-cli -am package -DskipTests   (or set AIV_JAR)" >&2
  exit 1
fi

# Simulate the pull-request title the GitHub Action would supply.
export AIV_PR_TITLE="fix stuff"

java -jar "$jar" \
  --workspace "$here" \
  --diff-json "$here/sample-change.diff.json" \
  --output-json "$here/demo-report.json"

echo
echo "Full machine-readable evidence written to demo-report.json"
