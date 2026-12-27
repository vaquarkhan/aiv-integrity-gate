# syntax

Parse-validity pre-gate. Flags changed files that a parser confirms are invalid. A file it cannot check is reported as `syntax.unverified`, not as a pass.

## Rules

- `syntax.parse`: the file failed a language-aware parse check. Blocks.
- `syntax.unverified`: the file was not checked (missing toolchain, JSX/TSX, templated YAML/JSON, `tsconfig*.json`, JSON with comments, JavaScript that Node cannot parse, fixture or vendored trees, or a parse failure that already existed on the base). Advisory unless `strict_toolchains: true`.

## Languages

- **Java**: JavaParser at Java 21 level, in process. `.java` files whose first non-blank character is `#` are unverified.
- **YAML**: SnakeYAML safe loader, in process; multi-document files are fine. Helm/Jinja templates (`{{` / `{%`) are unverified.
- **JSON**: strict RFC 8259 parser (`JsonLite`), in process. JSON that is only valid with comments or trailing commas (JSONC) is unverified.
- **Python**: `ast.parse` through a local interpreter (`python`, override with `-Daiv.python.command=...`).
- **JavaScript**: `node --check` for `.js` / `.mjs` / `.cjs` (override `-Daiv.node.command=...`). JSX, decorators, `import defer` / `import source` and V8 `%Name(` calls are `syntax.unverified` when Node rejects them. HTML inside strings is not treated as JSX.
- **TypeScript**: Node type stripping plus check for `.ts` / `.mts` when the runtime supports it. JSX/TSX is unverified.
- **Go**: `gofmt` on stdin (override `-Daiv.gofmt.command=...`).

When Python, Node or gofmt is not installed, files of that language are `syntax.unverified`. Parse failures under `fixtures/`, `testdata/`, `__snapshots__/`, `golden/`, `testcases/`, root `deps/`, `vendor/` and `third_party/` are also unverified. A modified file whose base version fails the same check is unverified with "already did not parse before this change".

## Design

Precision-first: AIV blocks only on a confirmed parse failure and names every file it could not check, so a missing toolchain is visible instead of silently passing.
