---
id: aiv-blocking
kind: deterministic
command: python3 {{HARNESS_DIR}}/tools/aiv-aidlc-sensor.py --file {{file_path}} --blocking
default_severity: blocking
description: Fail-closed, file-local AIV integrity check for one saved code file; requires AIV_POLICY_REF and a local deterministic profile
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

# AIV integrity sensor (blocking)

Fail-closed variant of the file-local sensor: it checks one saved file (`--file`),
not the whole change. It requires `AIV_POLICY_REF`, refuses workspace fallback,
and fails when AIV cannot run or when the profile declares package-registry,
external-tool, or decision-model inputs. Use a local deterministic AIV policy
for this sensor. A pass here is file-local evidence only; run
`aiv_aidlc_sensor.py --request change.json --blocking` for an authoritative
cross-file phase gate.
