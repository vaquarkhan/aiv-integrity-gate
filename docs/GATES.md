# Gate map

[Hello World](HELLO-WORLD.md) runs the default-on gates in one lab. Use this page to open a single gate. Configuration keys are in [DEVELOPER-CONFIGURATION.md](DEVELOPER-CONFIGURATION.md). The reactor ships 23 gate ids. The five gates after `change-policy` are advisory and off by default.

**Default** is what runs with no `.aiv/config.yaml`: ten gates, five blocking and five advisory. A gate that is **off** runs only when the config enables it. A config file that omits a gate uses a different fallback (for example `security` is off there); see [which gates run by default](DEVELOPER-CONFIGURATION.md#default-gates).

| Gate | Default | What a user checks | Lab |
|------|---------|--------------------|-----|
| `syntax` | on, blocks | Changed source parses. Java, Python, YAML, and JSON parse in process. Embedded SWC covers TypeScript, JSX, and TSX. JavaScript uses Node. Missing required toolchains are reported, not treated as success. | [syntax](HELLO-WORLD.md#7-gate-1-syntax) |
| `invariant` | on, blocks | Conflict markers, placeholders, pasted edit instructions, and provenance trailers in source. | [invariant](HELLO-WORLD.md#8-gate-2-invariant) |
| `dependency` | on, blocks | Java and Python imports match the local manifest, standard library, or first-party package. | [dependency](HELLO-WORLD.md#9-gate-3-dependency) |
| `package-existence` | on, blocks | A newly declared package is found, absent, or unverified at a registry. | [package-existence](HELLO-WORLD.md#10-gate-4-package-existence) |
| `test-adequacy` | on, advisory | An added test with no assertion blocks only when the repository sets the gate to `severity: fail`; the defaults and shipped presets use `warn`. Missing tests, tests that never mention the changed production symbols, weakened tests (deleted, disabled, or assertion removed), and uncovered added lines from an optional coverage report are advisory. A comment-only production change needs no test. | [test-adequacy](HELLO-WORLD.md#11-gate-5-test-adequacy) |
| `security` | on, blocks | High-confidence credentials and private-key headers on changed lines. | [security](HELLO-WORLD.md#12-gate-6-security) |
| `design` | on, advisory | Repository rules for forbidden and required calls. | [design](HELLO-WORLD.md#13-gate-7-design) |
| `rules` | off | Shipped or project YAML rules. The Airflow pack is `packs: [airflow]`. An empty `rules_files` glob is skipped. | [rules](HELLO-WORLD.md#14-gate-8-rules) |
| `density` | on, advisory | Low-signal or oversized changes. Keep this advisory until the repository has a baseline. | [density](HELLO-WORLD.md#15-gate-9-density) |
| `cohesion` | on, advisory | One change touches too many unrelated areas. | [cohesion](HELLO-WORLD.md#16-gate-10-cohesion) |
| `duplication` | on, advisory | Copied blocks across the change. Advisory in the shipped presets. | [duplication](HELLO-WORLD.md#17-gate-11-duplication) |
| `external` | off | A trusted local tool, with SARIF folded into the same receipt. | [external](HELLO-WORLD.md#18-gate-12-external) |
| `doc-integrity` | off | Local links, paths, and commands named by the docs rules. | [doc-integrity](HELLO-WORLD.md#19-gate-13-doc-integrity) |
| `pr-metadata` | off | Pull request title, body, and disclosure fields the project requires. Bot authors are exempt by default. | [pr-metadata](HELLO-WORLD.md#20-gate-14-pr-metadata) |
| `license-header` | off | Required header text on new source files. | [license-header](HELLO-WORLD.md#21-gate-15-license-header) |
| `jev` | off | Optional one-finding model packets. The result is always advisory. `hide_rules` defaults to empty; hiding authority can be granted only to calibrated rule families. Hard findings are never eligible. | [jev](HELLO-WORLD.md#22-gate-16-jev) |
| `review-routing` | off | Deterministic review tier from paths, lines, and files. Never fails CI. | [review-routing](HELLO-WORLD.md#23-gate-17-review-routing) |
| `change-policy` | off | Declarative PR-shape policies. The `oss-maintainer` pack stays advisory except mega-diff. | [change-policy](HELLO-WORLD.md#24-gate-18-change-policy) |
| `deadcode` | off | Commented-out code blocks added by the change. | [deadcode](HELLO-WORLD.md#25-gate-19-deadcode) |
| `build-smell` | off | Hardcoded paths and unpinned container base images in build files, and CI changes that hide failing tests (`ci-weakened`). | [build-smell](HELLO-WORLD.md#26-gate-20-build-smell) |
| `tangled-change` | off | One change touches more file categories than `max_categories`. | [tangled-change](HELLO-WORLD.md#27-gate-21-tangled-change) |
| `review-effort` | off | Size band from changed lines and files. Never blocks. | [review-effort](HELLO-WORLD.md#28-gate-22-review-effort) |
| `change-category` | off | One category from the title or the files. `review_categories` marks worth review or deprioritised. | [change-category](HELLO-WORLD.md#29-gate-23-change-category) |

After the gate lab, Hello World continues with the JSON and SARIF report, the trusted-policy check, `aiv verify`, and the audit chain.
