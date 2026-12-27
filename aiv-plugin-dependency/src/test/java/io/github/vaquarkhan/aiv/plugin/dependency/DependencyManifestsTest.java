/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.dependency;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DependencyManifestsTest {

    private static AIVContext context(Path dir, List<ChangedFile> files) {
        return new AIVContext(dir, new Diff("b", "h", files, ""), new AIVConfig(List.of(), Map.of()));
    }

    @Test
    void readsInConstraintsSetupAndRequirementsFolder(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        Files.writeString(dir.resolve("requirements.in"), "requests\n");
        Files.writeString(dir.resolve("constraints.txt"), "urllib3\n");
        Files.createDirectories(dir.resolve("requirements"));
        Files.writeString(dir.resolve("requirements").resolve("docs.txt"), "mkdocs\n");
        Files.writeString(dir.resolve("setup.cfg"), """
                [options]
                install_requires =
                    click
                tests_require =
                    pytest
                [options.extras_require]
                docs =
                    sphinx
                """);
        Files.writeString(dir.resolve("setup.py"), "install_requires=['rich>=1']\n");
        Files.writeString(dir.resolve("environment-dev.yaml"), "dependencies:\n  - pip:\n    - httpx\n");
        var gate = new DependencyGate();
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import flask\nimport requests\nimport urllib3\nimport mkdocs\nimport click\nimport rich\nimport httpx\n"))))
                .isPassed());
        assertFalse(gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                "import not_declared_anywhere\n")))).isPassed());
    }

    @Test
    void topLevelFolderIsFirstParty(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        Files.createDirectories(dir.resolve("docs_src"));
        var gate = new DependencyGate();
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("tests/test_docs.py", ChangedFile.ChangeType.ADDED,
                "import docs_src\n")))).isPassed());
        assertTrue(DependencyGate.topLevelDirectories(null).isEmpty());
        assertTrue(DependencyGate.topLevelDirectories(dir.resolve("missing")).isEmpty());
        DependencyGate.topLevelListFailureForTest = true;
        try {
            assertTrue(DependencyGate.topLevelDirectories(dir).isEmpty());
        } finally {
            DependencyGate.topLevelListFailureForTest = false;
        }
    }

    @Test
    void unreadableRequirementsFolderIsIgnored(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        Files.createDirectories(dir.resolve("requirements"));
        Files.writeString(dir.resolve("requirements").resolve("docs.txt"), "mkdocs\n");
        DependencyGate.requirementsListFailureForTest = true;
        try {
            var gate = new DependencyGate();
            assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                    "import flask\n")))).isPassed());
            assertFalse(gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                    "import mkdocs\n")))).isPassed());
        } finally {
            DependencyGate.requirementsListFailureForTest = false;
        }
    }

    @Test
    void modulePomDeclaresJavaImport(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), """
                <project><groupId>org.example</groupId><artifactId>root</artifactId></project>
                """);
        Path module = Files.createDirectories(dir.resolve("flink-core"));
        Files.writeString(module.resolve("pom.xml"), """
                <project>
                  <groupId>org.example</groupId>
                  <artifactId>flink-core</artifactId>
                  <dependencies>
                    <dependency>
                      <groupId>com.google.guava</groupId>
                      <artifactId>guava</artifactId>
                    </dependency>
                  </dependencies>
                </project>
                """);
        var gate = new DependencyGate();
        assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("flink-core/src/Main.java",
                ChangedFile.ChangeType.ADDED, "import com.google.common.collect.Lists;\nclass Main {}\n")))).isPassed());
        assertFalse(gate.evaluate(context(dir, List.of(new ChangedFile("other/src/Main.java",
                ChangedFile.ChangeType.ADDED, "import com.google.common.collect.Lists;\nclass Main {}\n")))).isPassed());
    }

    @Test
    void parsersCollectDeclaredNames() {
        assertTrue(DependencyGate.requirementsNames("flask>=1\n-r other.txt\n# c\n").contains("flask"));
        assertTrue(DependencyGate.setupCfgNames("[options]\ninstall_requires =\n    click\n").contains("click"));
        assertTrue(DependencyGate.setupPyNames("extras_require={'docs': ['sphinx']}").contains("sphinx"));
        assertTrue(DependencyGate.isPythonManifestName("requirements.in"));
        assertTrue(DependencyGate.isPythonManifestName("constraints-dev.txt"));
        assertTrue(DependencyGate.isPythonManifestName("setup.cfg"));
        assertTrue(DependencyGate.isPythonManifestName("setup.py"));
        assertTrue(DependencyGate.isPythonManifestName("environment-dev.yml"));
        assertTrue(DependencyGate.setupCfgNames(null).isEmpty());
        assertTrue(DependencyGate.setupCfgNames("""
                [options]

                # comment
                ; also a comment
                install_requires =
                    click, , # skip
                """).contains("click"));
        assertTrue(DependencyGate.setupCfgNames("""
                [options]
                install_requires =
                    click>=8
                tests_require =
                    pytest
                [options.extras_require]
                docs =
                    sphinx
                name = ignored
                """).containsAll(java.util.Set.of("click", "pytest", "sphinx")));
        java.util.Set<String> env = new java.util.HashSet<>();
        DependencyGate.environmentNames("dependencies:\n  - httpx\n", env);
        assertTrue(env.contains("httpx"));
    }

    @Test
    void unreadableManifestIsIgnored(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("requirements.txt"), "flask\n");
        Files.writeString(dir.resolve("setup.py"), "install_requires=['rich']\n");
        DependencyGate.manifestReadFailureForTest = true;
        try {
            var gate = new DependencyGate();
            assertTrue(gate.evaluate(context(dir, List.of(new ChangedFile("app.py", ChangedFile.ChangeType.ADDED,
                    "import anything\n")))).isPassed());
        } finally {
            DependencyGate.manifestReadFailureForTest = false;
        }
    }

    @Test
    void nearestJavaPrefixesWithoutWorkspaceReturnsRoot() {
        var gate = new DependencyGate();
        Set<String> root = Set.of("org.example");
        assertTrue(gate.nearestJavaPrefixes(null, "a/B.java", root, new java.util.HashMap<>()).contains("org.example"));
    }
}
