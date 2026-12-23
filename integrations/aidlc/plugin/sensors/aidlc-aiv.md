---
id: aiv
kind: deterministic
command: python3 {{HARNESS_DIR}}/tools/aiv-aidlc-sensor.py --file {{file_path}}
default_severity: advisory
description: File-local deterministic integrity evidence for one saved code file through AIV Integrity Gate
category: code-quality
matches: "**/*.{java,py,js,ts,go,kt,kts,scala,rb,c,cc,cpp,h,hpp,sh,yaml,yml,json}"
input_schema:
  file_path: string
output_schema:
  pass: boolean
  violations:
    - file: string
      line: number
      rule: string
      message: string
timeout_seconds: 60
---

# AIV integrity sensor

Runs `aiv verify` on one saved Construction code file (`--file`, an empty raw
diff) and returns file-local findings in the standard AI-DLC sensor result shape.
This is file-local evidence, not an authoritative phase gate: checks that need the
changed-file set or exact added lines (tests next to production code, manifest
changes, duplication, cohesion) do not see the rest of the change. Use
`aiv_aidlc_sensor.py --request change.json` for the phase boundary. It also surfaces
any registry, external-tool, or decision-model dependency as
`aiv.integration.external-input`, so a blocking deterministic profile fails
closed instead of silently depending on mutable external state.

Set `AIV_JAR` to the AIV CLI jar. Set `AIV_POLICY_REF` to the protected base ref.
The plugin is advisory by default; use the tool's `--blocking` mode for a
fail-closed integration where the host supports blocking sensor enforcement.
