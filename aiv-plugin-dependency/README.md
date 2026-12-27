# Module: `aiv-plugin-dependency` (gate `dependency`)

The dependency gate checks that newly used Java and Python import roots are backed by the project dependency manifests or recognized as standard-library/first-party code.

## Architecture role

Default-on hard gate. It is a local manifest consistency check and makes no registry/network call. Registry existence is the separate `package-existence` gate.

## Runtime flow

1. Select changed Java/Python source files.
2. Extract import roots from source text.
3. Read Maven and Python dependency metadata from the source workspace.
4. Add Java standard roots and Python standard-library names.
5. Discover first-party Python names with a bounded walk: every `name.py` and every package directory (`__init__.py`) at any depth, every non-hidden top-level folder, and a folder of Python files that has no `__init__.py`, plus the directories that hold the change's own `.py` files. Hidden directories, `venv`, `site-packages`, `dist-packages`, `node_modules` and `__pycache__` are skipped so installed packages never count as first-party. The walk is bounded at 12 levels and 200,000 paths and runs only when the change touches a `.py` file.
6. Apply configured approved roots.
7. Return unresolved-import findings.

## Inputs

Java imports are compared with known JDK roots, project packages, Maven group/artifact-derived roots from the root `pom.xml` and from Maven module `pom.xml` files between a file and the root, and configured entries. Python imports are compared with dependency names from `requirements*.txt` / `.in`, `constraints*.txt`, a `requirements/` folder, `pyproject.toml`, lockfiles, conda `environment*.yml`, `setup.cfg` and `setup.py`, plus the standard library, discovered first-party packages, and configured entries. Any recognized Python manifest turns import checking on.

## Configuration

```yaml
gates:
  - id: dependency
    enabled: true
    severity: fail
    config:
      whitelist: [com.acme.sdk, company_internal, generated_api]
```

`whitelist` is the only configuration key this gate reads. An entry must equal the imported Java package (for `import com.acme.sdk.Client`, the entry is `com.acme.sdk`) or the top-level Python module (`company_internal` for `from company_internal.api import x`). Use it for internal or generated roots that cannot be derived from a public manifest, and keep it narrow and under reviewed base-ref policy. `allow` is a `package-existence` key and has no effect here; the gate always scans `.java` and `.py` files.

## Rule

`dependency.unresolved-import` (Java) and `dependency.unresolved-python-import` (Python) identify the source file and import not backed by the available project evidence.

## Example

```python
import requests
import internal_sdk
```

`requests` passes when declared in requirements/pyproject. `internal_sdk` requires first-party discovery or a `whitelist` entry.

## Failure behavior

A confirmed unresolved import blocks. Repository layouts outside conventional discovery may need configuration. The check is prefix/root based, so it does not resolve every package manager edge case or compile code.

## Interactions

- `package-existence` asks whether a newly declared package exists remotely.
- `syntax` asks whether the source parses.
- `external` can run Maven/Gradle/pip/type-check tools for authoritative resolution.
- Frozen policy prevents a PR from adding itself to `whitelist` during the same strict run.

## Extension points

Add manifest readers/import grammars only with tests for aliases, comments, multiline forms, standard library, first-party layout, and ambiguous mapping. Keep registry/network work outside this module.

## Tests and build

`DependencyGateTest` covers Java/Python imports, manifests, whitelist entries, standard and first-party packages, extensions, failures, and ServiceLoader. `DependencyManifestsTest` covers the extra Python manifests, Maven module `pom.xml` files and top-level folders. `KnownJavaPackageRootsTest` covers the JDK root catalog.

```bash
mvn -pl aiv-plugin-dependency test
mvn -pl aiv-plugin-dependency verify
```

## Boundary

This gate provides deterministic local evidence that imports are declared. It does not prove dependency availability, version compatibility, API existence, or successful compilation.
