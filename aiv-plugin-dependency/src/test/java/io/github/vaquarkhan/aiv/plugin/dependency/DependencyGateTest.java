/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.dependency;

import io.github.vaquarkhan.aiv.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DependencyGateTest {

    @Test
    void getId() {
        assertEquals("dependency", new DependencyGate().getId());
    }

    @Test
    void passesWhenNoJavaOrPythonFiles() {
        var gate = new DependencyGate();
        var ctx = context(List.of(new ChangedFile("readme.md", ChangedFile.ChangeType.ADDED, "# doc")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void passesWhenJavaImportInPom(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>app</artifactId>
              <dependencies>
                <dependency><groupId>org.apache.iceberg</groupId><artifactId>iceberg-api</artifactId></dependency>
              </dependencies>
            </project>
            """);
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED,
                "import org.apache.iceberg.Table;\nclass Main {}")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void failsWhenJavaImportNotInPom(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>app</artifactId>
              <dependencies>
                <dependency><groupId>org.apache.iceberg</groupId><artifactId>iceberg-api</artifactId></dependency>
              </dependencies>
            </project>
            """);
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED,
                "import com.fake.attacker.Evil;\nclass Main {}")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("not covered by declared dependencies"));
    }

    @Test
    void passesWhenGuavaImportMatchesKnownMapping(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>app</artifactId>
              <dependencies>
                <dependency><groupId>com.google.guava</groupId><artifactId>guava</artifactId></dependency>
              </dependencies>
            </project>
            """);
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("U.java", ChangedFile.ChangeType.ADDED,
                "import com.google.common.collect.ImmutableList;\nclass U { void x() { ImmutableList.of(); } }")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void extractGroupIdPrefersProjectAfterParent() {
        String xml = """
                <project>
                <parent><groupId>org.springframework.boot</groupId></parent>
                <groupId>com.example.app</groupId>
                </project>
                """;
        assertEquals("com.example.app", DependencyGate.extractGroupId(xml));
    }

    @Test
    void extractGroupIdReturnsNullWhenNoProjectGroupId() {
        assertNull(DependencyGate.extractGroupId("<project><artifactId>only</artifactId></project>"));
    }

    @Test
    void skipsJavaFileWhenSourceDoesNotParse(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>app</artifactId>
            </project>
            """);
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("Broken.java", ChangedFile.ChangeType.ADDED, "class {")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void passesWhenPythonImportInRequirements(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\nrequests\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import flask\nfrom requests import get\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void failsWhenPythonImportNotInRequirements(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import fake_attacker\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("requirements.txt"));
    }

    @Test
    void relativePythonImportsAreFirstPartyAndDoNotCrash(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("pkg/metrics/protocols.py", ChangedFile.ChangeType.ADDED,
                "from .. import Self\nfrom . import timers\nfrom .utils import helper\nfrom ..base.io import read\n")));
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed(), r.getMessage());
        assertTrue(r.getFindings().isEmpty());
    }

    @Test
    void relativeImportDoesNotHideAnUnresolvedAbsoluteImport(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "from . import local\nimport fake_attacker\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertEquals("dependency.unresolved-python-import", r.getFindings().get(0).getRuleId());
        assertEquals(2, r.getFindings().get(0).getStartLine());
    }

    @Test
    void passesWhenPythonStdlibImportNotInRequirements(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import os\nfrom pathlib import Path\nimport json\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void passesWhenPythonFirstPartyImportNotInRequirements(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        Path pkg = dir.resolve("mypkg");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("__init__.py"), "");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import mypkg\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void loadPythonFirstPartyPackagesFindsNestedModulesAndHandlesNull(@TempDir Path dir) throws Exception {
        var gate = new DependencyGate();
        assertTrue(gate.loadPythonFirstPartyPackages(null).isEmpty());
        assertTrue(gate.loadPythonFirstPartyPackages(Path.of("definitely-missing-aiv-ws-zzz")).isEmpty());

        Path top = dir.resolve("toppkg");
        Path nested = top.resolve("nested");
        Files.createDirectories(nested);
        Files.writeString(top.resolve("__init__.py"), "");
        Files.writeString(nested.resolve("__init__.py"), "");
        Files.writeString(nested.resolve("helper_mod.py"), "");
        Files.writeString(nested.resolve("notes.txt"), "");
        Set<String> pkgs = gate.loadPythonFirstPartyPackages(dir);
        assertEquals(Set.of("toppkg", "nested", "helper_mod"), pkgs);

        assertTrue(gate.loadPythonFirstPartyPackages(dir, 1).isEmpty());
        assertTrue(gate.loadPythonFirstPartyPackages(dir, -1).isEmpty());

        Path deep = Files.createDirectories(dir.resolve("a/b/c/d/e/f/g/h/i"));
        Files.writeString(deep.resolve("deep_helper.py"), "");
        assertTrue(gate.loadPythonFirstPartyPackages(dir).contains("deep_helper"));

        Path flat = Files.createDirectories(dir.resolve("flat-ws"));
        Files.writeString(flat.resolve("only.py"), "");
        assertTrue(gate.loadPythonFirstPartyPackages(flat, 1).isEmpty());
        assertEquals(Set.of("only"), gate.loadPythonFirstPartyPackages(flat, 2));
    }

    @Test
    void importNameMayJoinDistributionWords(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pyproject.toml"), "[project]\ndependencies = [\"opensearch-py>=2\"]\n");
        var gate = new DependencyGate();
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("a.py", ChangedFile.ChangeType.ADDED,
                "import opensearchpy\n")))).isPassed());
        assertFalse(gate.evaluate(context(dir, List.of(new ChangedFile("b.py", ChangedFile.ChangeType.ADDED,
                "import opensearchx\n")))).isPassed());
        assertTrue(DependencyGate.joinedWords("google-api-core", "api_core"));
        assertFalse(DependencyGate.joinedWords("opensearch-py", "opensearch"));
        assertFalse(DependencyGate.joinedWords("a-b-c", "abcd"));
    }

    @Test
    void installedPackageTreesAreNotFirstParty(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        for (String tree : List.of(".venv/lib/python3.12/site-packages/requests", ".git/hooks/boto3", "venv/lib/yaml",
                "lib/site-packages/numpy", "lib/dist-packages/pandas", "web/node_modules/attr", "app/__pycache__/torch")) {
            Path pkg = Files.createDirectories(dir.resolve(tree));
            Files.writeString(pkg.resolve("__init__.py"), "");
        }
        var gate = new DependencyGate();
        Set<String> modules = gate.loadPythonFirstPartyPackages(dir);
        for (String name : List.of("requests", "boto3", "yaml", "numpy", "pandas", "attr", "torch")) {
            assertFalse(modules.contains(name), name);
        }
        var result = gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import requests\n"))));
        assertFalse(result.isPassed());
        assertTrue(result.getMessage().contains("'requests'"), result.getMessage());
    }

    @Test
    void moduleImportedFromAnotherDirectoryIsFirstParty(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pyproject.toml"), "[project]\ndependencies = [\"rich\"]\n");
        Path script = Files.createDirectories(dir.resolve("scripts/in_container"));
        Files.writeString(script.resolve("install_development_dependencies.py"), "X = 1\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("scripts/tests/in_container/test_install.py",
                ChangedFile.ChangeType.ADDED, "import install_development_dependencies\nimport numpy\n")));
        var result = gate.evaluate(ctx);
        assertEquals(1, result.getFindings().size(), result.getMessage());
        assertTrue(result.getMessage().contains("'numpy'"), result.getMessage());
    }

    @Test
    void packageAddedWithoutInitIsFirstPartyForItsOwnTests(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "requests\n");
        String pkg = "providers/google/tests/system/google/resources_cleanup/resource_cleanup_tool";
        Files.createDirectories(dir.resolve(pkg));
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(
                new ChangedFile(pkg + "/helpers.py", ChangedFile.ChangeType.ADDED, "X = 1\n"),
                new ChangedFile("providers/google/tests/unit/google/resources_cleanup/test_helpers.py",
                        ChangedFile.ChangeType.ADDED, "from resource_cleanup_tool.helpers import X\n"),
                new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "import not_python\n"),
                new ChangedFile("top_level.py", ChangedFile.ChangeType.ADDED, "import requests\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
        assertEquals(Set.of("resource_cleanup_tool", "resources_cleanup"),
                DependencyGate.changedPythonPackages(ctx.getDiff().getChangedFiles()));
    }

    @Test
    void passesWithWhitelist() {
        var gate = new DependencyGate();
        var config = new AIVConfig(
                List.of(new AIVConfig.GateConfig("dependency", true, Map.of("whitelist", List.of("com.fake.attacker")))),
                Map.of());
        var diff = new Diff("main", "HEAD", List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED,
                "import com.fake.attacker.Evil;\nclass Main {}")), "");
        var ctx = new AIVContext(Path.of("."), diff, config);
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void passesWhenPythonImportInPyprojectToml(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pyproject.toml"), """
            [project]
            dependencies = ["flask>=1.0", "requests"]
            """);
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import flask\nfrom requests import get\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void passesWhenDependencyFilesUnreadable(@TempDir Path dir) throws Exception {
        Files.createDirectory(dir.resolve("pom.xml"));
        Files.createDirectory(dir.resolve("requirements.txt"));

        var gate = new DependencyGate();
        var ctx = context(dir, List.of(
                new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED, "import com.fake.attacker.Evil;\nclass Main {}"),
                new ChangedFile("app.py", ChangedFile.ChangeType.ADDED, "import fake_attacker\n")
        ));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void treatsComSunImportsAsBuiltin(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>app</artifactId>
            </project>
            """);
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED,
                "import com.sun.net.httpserver.HttpServer;\nclass Main {}")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void monorepoUsesNearestManifestAndOnlyAddedImportLines(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pyproject.toml"), "[project]\ndependencies = [\"apache-airflow-core\"]\n");
        Path breeze = Files.createDirectories(dir.resolve("dev/breeze/src/airflow_breeze"));
        Files.writeString(dir.resolve("dev/breeze/pyproject.toml"), """
            [project]
            name = "apache-airflow-breeze"
            dependencies = [
                "click>=8.1",
                "rich[jupyter]>=13",
            ]
            """);
        String content = "import click\nimport yaml\nimport rich\n";
        Files.writeString(breeze.resolve("cmd.py"), content);
        String path = "dev/breeze/src/airflow_breeze/cmd.py";
        var gate = new DependencyGate();
        var addsRich = context(dir, List.of(new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, content)),
                "--- a/" + path + "\n+++ b/" + path + "\n@@ -1,2 +1,3 @@\n import click\n import yaml\n+import rich\n");
        assertTrue(gate.evaluate(addsRich).isPassed());
        var addsYaml = context(dir, List.of(new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, content)),
                "--- a/" + path + "\n+++ b/" + path + "\n@@ -1,2 +1,3 @@\n import click\n+import yaml\n import rich\n");
        var result = gate.evaluate(addsYaml);
        assertFalse(result.isPassed());
        assertTrue(result.getMessage().contains("'yaml'"));
    }

    @Test
    void modifiedFileWithoutAddedLinesIsNotScanned(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "requests\n");
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("old.py", ChangedFile.ChangeType.MODIFIED, "import yaml\n")),
                "--- a/other.py\n+++ b/other.py\n@@ -1 +1 @@\n+x = 1\n--- a/gone.py\n+++ /dev/null\n@@ -1 +0,0 @@\n-x\n");
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void siblingModulesAndPackagesAreFirstParty(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "requests\n");
        Path prek = Files.createDirectories(dir.resolve("scripts/ci/prek"));
        Files.writeString(prek.resolve("common_prek_utils.py"), "X = 1\n");
        Files.createDirectories(prek.resolve("helpers"));
        var gate = new DependencyGate();
        var ctx = context(dir, List.of(new ChangedFile("scripts/ci/prek/check.py", ChangedFile.ChangeType.ADDED,
                "import common_prek_utils\nfrom helpers import x\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
        assertTrue(DependencyGate.siblingModules(null, "a.py").isEmpty());
        assertEquals(Set.of("missing", "dir"), DependencyGate.siblingModules(dir, "missing/dir/a.py"));
        var ownPackage = context(dir, List.of(new ChangedFile("airflow-core/src/airflow/models/xcom.py",
                ChangedFile.ChangeType.ADDED, "import airflow\nfrom airflow.models import base\nimport numpy\n")));
        var res = gate.evaluate(ownPackage);
        assertEquals(1, res.getFindings().size(), res.getMessage());
        assertTrue(res.getMessage().contains("numpy"), res.getMessage());
        assertEquals(Set.of(), gate.nearestPythonDependencies(null, "a.py", Set.of(), new java.util.HashMap<>()));
        assertEquals(Set.of("r"), gate.nearestPythonDependencies(dir, "../outside/a.py", Set.of("r"), new java.util.HashMap<>()));
    }

    @Test
    void distributionWordsTestRunnerSrcLayoutAndProseImports(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "apache-airflow>=3\npydantic-ai-slim\nPyJWT\n");
        Files.createDirectories(dir.resolve("devel-common/src/tests_common"));
        Files.createDirectories(dir.resolve("providers/http/src/http_pkg"));
        Files.createDirectories(dir.resolve("node_modules/x/src/hidden_pkg"));
        Files.createDirectories(dir.resolve(".git/x/src/git_pkg"));
        Files.createDirectories(dir.resolve("src/top_pkg"));
        var gate = new DependencyGate();
        String test = "import pytest\nimport pytest_asyncio\nimport airflow\nfrom pydantic_ai import Agent\n"
                + "import tests_common, http_pkg\nfrom top_pkg import x\n"
                + "\"\"\"Docs: import the scheduler first, then\nfrom the parser import nothing.\"\"\"\n";
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("pkg/tests/test_a.py",
                ChangedFile.ChangeType.ADDED, test)))).isPassed());
        var src = gate.evaluate(context(dir, List.of(new ChangedFile("pkg/a.py", ChangedFile.ChangeType.ADDED,
                "import pytest\n"))));
        assertFalse(src.isPassed());
        var hidden = gate.evaluate(context(dir, List.of(new ChangedFile("pkg/b.py", ChangedFile.ChangeType.ADDED,
                "import hidden_pkg  # noqa\nimport git_pkg\n"))));
        assertTrue(hidden.getMessage().contains("hidden_pkg"), hidden.getMessage());
        Files.createDirectories(dir.resolve("sdk/core"));
        Files.writeString(dir.resolve("sdk/requirements.txt"), "uuid6\n");
        Files.writeString(dir.resolve("sdk/core/pyproject.toml"), "[project]\ndependencies = [\"httpx\"]\n");
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("sdk/core/c.py", ChangedFile.ChangeType.ADDED,
                "import httpx\nimport uuid6\nimport jwt\nimport airflow\n")))).isPassed());
        assertEquals(Set.of(), DependencyGate.srcLayoutPackages(null));
        assertEquals(Set.of("tests_common", "http_pkg", "top_pkg"), DependencyGate.srcLayoutPackages(dir));
    }

    @Test
    void lockfilePackagesStdlibAndStringContentsAreNotUndeclared(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pyproject.toml"), "[project]\ndependencies = [\"apache-airflow\"]\n");
        Files.writeString(dir.resolve("uv.lock"), "version = 1\n\n[[package]]\nname = \"pydantic\"\nversion = \"2\"\n");
        var gate = new DependencyGate();
        String content = "import posixpath\nimport pydantic\nDAG_FILE = \"\"\"\nimport mydule\nfrom other import x\n\"\"\"\n"
                + "def f():\n    '''Docs.'''\n    return 1\nimport made_up_pkg\n";
        var res = gate.evaluate(context(dir, List.of(new ChangedFile("providers/x/a.py",
                ChangedFile.ChangeType.ADDED, content))));
        assertEquals(1, res.getFindings().size(), res.getMessage());
        assertTrue(res.getMessage().contains("made_up_pkg"), res.getMessage());
        assertEquals(10, res.getFindings().get(0).getStartLine());
    }

    @Test
    void javaImportsAreScopedToAddedLines(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"),
                "<project><groupId>org.example</groupId><dependencies></dependencies></project>");
        String content = "import com.fake.Old;\nimport com.fake.New;\nclass Main {}";
        var gate = new DependencyGate();
        var addsNothingImported = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.MODIFIED,
                content)), "--- a/Main.java\n+++ b/Main.java\n@@ -1,3 +1,3 @@\n-class X {}\n+class Main {}\n");
        assertTrue(gate.evaluate(addsNothingImported).isPassed());
        var addsNew = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.MODIFIED, content)),
                "--- a/Main.java\n+++ b/Main.java\n@@ -1,2 +1,2 @@\n import com.fake.Old;\n+import com.fake.New;\n");
        var result = gate.evaluate(addsNew);
        assertFalse(result.isPassed());
        assertTrue(result.getMessage().contains("com.fake.New"));
        assertFalse(result.getMessage().contains("com.fake.Old"));
    }

    @Test
    void pyprojectDependenciesReadsAllDependencyTables() {
        Set<String> deps = DependencyGate.pyprojectDependencies("""
            # Licensed to the Apache Software Foundation

            [build-system]
            requires = ["hatchling"]
            [project]
            name = "demo"
            dependencies = ["flask>=1.0", 'pendulum ; python_version>"3.9"']
            [project.optional-dependencies]
            k8s = [
                "kubernetes[adal]>=29",  # comment ]
            ]
            [dependency-groups]
            dev = ["pytest"]
            [tool.poetry.dependencies]
            python = "^3.10"
            "sqlalchemy" = "^2.0"
            [tool.poetry.group.test.dependencies]
            mock = "*"
            [tool.ruff]
            line-length = 110
            """);
        assertEquals(Set.of("flask", "pendulum", "kubernetes", "pytest", "python", "sqlalchemy", "mock"), deps);
    }

    @Test
    void readsDevRequirementsCondaEnvAndNamespaceFolders(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements-dev.txt"), "feedparser\n");
        Files.writeString(dir.resolve("environment.yml"), "dependencies:\n  - python=3.11\n  - sqlalchemy\n  - pip:\n    - httpx\n");
        Path docs = Files.createDirectories(dir.resolve("docs_src").resolve("events"));
        Files.writeString(docs.resolve("main.py"), "VALUE = 1\n");
        var gate = new DependencyGate();
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("tests/test_feed.py", ChangedFile.ChangeType.ADDED,
                "import feedparser\nimport sqlalchemy\nimport httpx\nfrom docs_src.events import main\n")))).isPassed());
        assertFalse(gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import not_declared_anywhere\n")))).isPassed());
        assertTrue(DependencyGate.isPythonManifestName("requirements-dev.txt"));
        assertFalse(DependencyGate.isPythonManifestName("notes.txt"));
        assertFalse(DependencyGate.hasPythonManifest(dir.resolve("missing")));
        assertFalse(DependencyGate.hasPythonManifest(null));
        assertFalse(DependencyGate.isPythonManifestName(null));
        assertTrue(DependencyGate.isPythonManifestName("environment.yaml"));
        java.util.Set<String> conda = new java.util.HashSet<>();
        DependencyGate.condaDependencies("name: x\n  - pip\n  - feedparser>=1\n", conda);
        assertEquals(java.util.Set.of("feedparser"), conda);
        Path fileWs = dir.resolve("not-a-dir");
        Files.writeString(fileWs, "x");
        assertTrue(gate.evaluate(context(fileWs, List.of(new ChangedFile("z.py", ChangedFile.ChangeType.ADDED,
                "import os\n")))).isPassed());
        DependencyGate.manifestListFailureForTest = true;
        try {
            assertFalse(DependencyGate.hasPythonManifest(dir));
            assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("z.py", ChangedFile.ChangeType.ADDED,
                    "import os\n")))).isPassed());
        } finally {
            DependencyGate.manifestListFailureForTest = false;
        }
        DependencyGate.manifestReadFailureForTest = true;
        try {
            assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("z.py", ChangedFile.ChangeType.ADDED,
                    "import os\n")))).isPassed());
        } finally {
            DependencyGate.manifestReadFailureForTest = false;
        }
    }

    private AIVContext context(Path workspace, List<ChangedFile> files, String rawDiff) {
        var diff = new Diff("main", "HEAD", files, rawDiff);
        var config = new AIVConfig(List.of(new AIVConfig.GateConfig("dependency", true, Map.of())), Map.of());
        return new AIVContext(workspace, diff, config);
    }

    private AIVContext context(List<ChangedFile> files) {
        return context(Path.of("."), files);
    }

    private AIVContext context(Path workspace, List<ChangedFile> files) {
        var diff = new Diff("main", "HEAD", files, "");
        var config = new AIVConfig(List.of(new AIVConfig.GateConfig("dependency", true, Map.of())), Map.of());
        return new AIVContext(workspace, diff, config);
    }
}
