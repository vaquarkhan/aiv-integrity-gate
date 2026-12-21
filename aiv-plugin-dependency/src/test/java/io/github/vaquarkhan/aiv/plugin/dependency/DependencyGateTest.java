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
    void loadPythonFirstPartyPackagesSkipsNestedAndNull(@TempDir Path dir) throws Exception {
        var gate = new DependencyGate();
        assertTrue(gate.loadPythonFirstPartyPackages(null).isEmpty());
        assertTrue(gate.loadPythonFirstPartyPackages(Path.of("definitely-missing-aiv-ws-zzz")).isEmpty());

        Path top = dir.resolve("toppkg");
        Path nested = top.resolve("nested");
        Files.createDirectories(nested);
        Files.writeString(top.resolve("__init__.py"), "");
        Files.writeString(nested.resolve("__init__.py"), "");
        Set<String> pkgs = gate.loadPythonFirstPartyPackages(dir);
        assertTrue(pkgs.contains("toppkg"));
        assertFalse(pkgs.contains("nested"));

        assertTrue(gate.loadPythonFirstPartyPackages(dir, 1).isEmpty()
                || gate.loadPythonFirstPartyPackages(dir, 1).size() <= 1);
        assertTrue(gate.loadPythonFirstPartyPackages(dir, -1).isEmpty());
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

    private AIVContext context(List<ChangedFile> files) {
        return context(Path.of("."), files);
    }

    private AIVContext context(Path workspace, List<ChangedFile> files) {
        var diff = new Diff("main", "HEAD", files, "");
        var config = new AIVConfig(List.of(new AIVConfig.GateConfig("dependency", true, Map.of())), Map.of());
        return new AIVContext(workspace, diff, config);
    }
}
