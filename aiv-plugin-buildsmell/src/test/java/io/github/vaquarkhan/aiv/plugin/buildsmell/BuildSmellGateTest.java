/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.buildsmell;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildSmellGateTest {

    @Test
    void serviceLoaderDiscoversGate() {
        boolean found = false;
        for (QualityGate gate : ServiceLoader.load(QualityGate.class)) {
            if ("build-smell".equals(gate.getId())) {
                found = true;
            }
        }
        assertTrue(found);
        assertEquals("build-smell", new BuildSmellGate().getId());
    }

    @Test
    void flagsLatestImageAndRemoteUrl() {
        String docker = """
                FROM ubuntu:latest
                RUN curl https://random-host.net/x.sh
                """;
        GateResult result = run("", added("Dockerfile", docker));
        assertFalse(result.isPassed());
        assertFalse(result.blocksCi());
        assertEquals(2, result.getFindings().size());
    }

    @Test
    void pinnedImageAndSchemaUrlPass() {
        String docker = """
                FROM eclipse-temurin:21-jre
                COPY ./app.jar /app/app.jar
                """;
        String pom = "<url>https://repo.maven.apache.org/maven2</url>\n";
        assertTrue(run("", added("Dockerfile", docker), added("pom.xml", pom)).isPassed());
    }

    @Test
    void hardcodedPathIsFlaggedAndSourceFilesAreIgnored() {
        assertFalse(run("", added("ci/Dockerfile.dev", "COPY /Users/alice/app /app\n")).isPassed());
        assertTrue(run("", added("src/App.java", "String p = \"/Users/alice/app\";\n")).isPassed());
    }

    @Test
    void digestAndMissingTag() {
        assertTrue(BuildSmellGate.unpinned("ubuntu"));
        assertTrue(BuildSmellGate.unpinned("ubuntu:latest"));
        assertFalse(BuildSmellGate.unpinned("ubuntu@sha256:abc"));
        assertTrue(BuildSmellGate.unpinned("ubuntu:"));
    }

    @Test
    void modifiedFileUsesAddedLinesOnly() {
        String content = "FROM eclipse-temurin:21-jre\nFROM ubuntu:latest\n";
        String raw = """
                +++ b/Dockerfile
                @@ -1,1 +1,2 @@
                 FROM eclipse-temurin:21-jre
                +FROM ubuntu:latest
                """;
        GateResult result = run(raw, modified("Dockerfile", content));
        assertFalse(result.isPassed());
        assertEquals(2, result.getFindings().get(0).getStartLine());
    }

    @Test
    void skipsDeletedNullAndUnscopedModifiedFiles() {
        ChangedFile deleted = new ChangedFile("Dockerfile", ChangedFile.ChangeType.DELETED, "FROM ubuntu:latest\n");
        ChangedFile missing = new ChangedFile("Dockerfile", ChangedFile.ChangeType.ADDED, null);
        ChangedFile modified = modified("Dockerfile", "FROM ubuntu:latest\n");
        assertTrue(run("", deleted, missing, modified).isPassed());
        String raw = "+++ /dev/null\n@@ -1,1 +0,0 @@\n-FROM ubuntu:latest\n+++ b/Dockerfile\nindex 111..222\n@@ -1,1 +1,1 @@\n FROM eclipse-temurin:21-jre\n";
        assertTrue(run(raw, deleted, modified("Dockerfile", "FROM eclipse-temurin:21-jre\n")).isPassed());
        assertTrue(BuildSmellGate.addedLines(null).isEmpty());
    }

    @Test
    void buildFileNames() {
        assertTrue(BuildSmellGate.isBuildFile("Dockerfile"));
        assertTrue(BuildSmellGate.isBuildFile("build.gradle"));
        assertTrue(BuildSmellGate.isBuildFile("Makefile"));
        assertTrue(BuildSmellGate.isBuildFile(".github/workflows/ci.yml"));
        assertTrue(BuildSmellGate.isBuildFile(".gitlab-ci.yml"));
        assertFalse(BuildSmellGate.isBuildFile("src/App.java"));
        assertFalse(BuildSmellGate.disallowedUrl("https://www.w3.org/2001/XMLSchema"));
        assertTrue(BuildSmellGate.disallowedUrl("https://example.invalid/x"));
    }

    @Test
    void ciFailureMaskingOnAddedLinesIsFlagged() {
        String workflow = ".github/workflows/ci.yml";
        for (String line : List.of("        run: mvn -B verify || true", "        run: pytest || exit 0",
                "        run: make test || :", "        continue-on-error: true", "      - run: set +e",
                "        run: mvn -B verify -DskipTests", "        run: ./gradlew build -x test",
                "        run: pytest --collect-only")) {
            GateResult r = run("", added(workflow, line + "\n"));
            assertEquals(BuildSmellGate.CI_RULE, r.getFindings().get(0).getRuleId(), line);
            assertFalse(r.blocksCi());
        }
        GateResult gitlab = run("", added(".gitlab-ci.yml", "test:\n  allow_failure: true\n"));
        assertEquals(2, gitlab.getFindings().get(0).getStartLine());
        assertEquals(BuildSmellGate.CI_RULE,
                run("", added("pom.xml", "<testFailureIgnore>true</testFailureIgnore>\n")).getFindings().get(0).getRuleId());
        assertTrue(run("", added("Makefile", "clean:\n\trm -rf out || true\n")).isPassed());
        assertTrue(run("", added(workflow, "        run: mvn -B verify\n        continue-on-error: false\n")).isPassed());
    }

    @Test
    void removedTestCommandsAndDeletedWorkflowsAreFlagged() {
        String workflow = ".github/workflows/ci.yml";
        String content = "jobs:\n  build:\n    steps:\n      - run: mvn -B package\n";
        String removed = "--- a/" + workflow + "\n+++ b/" + workflow + "\n@@ -4,2 +4,1 @@\n"
                + "-      - run: mvn -B verify\n-      - run: pytest tests\n+      - run: mvn -B package\n";
        GateResult r = run(removed, modified(workflow, content));
        assertEquals(1, r.getFindings().size());
        assertTrue(r.getFindings().get(0).getMessage().contains("removes 2 test command line(s)"));

        String replaced = "--- a/" + workflow + "\n+++ b/" + workflow + "\n@@ -4,1 +4,1 @@\n"
                + "-      - run: mvn -B verify\n+      - run: ./mvnw -B verify\n";
        assertTrue(run(replaced, modified(workflow, "      - run: ./mvnw -B verify\n")).isPassed());

        GateResult deleted = run("", new ChangedFile(workflow, ChangedFile.ChangeType.DELETED, ""));
        assertTrue(deleted.getFindings().get(0).getMessage().startsWith("CI workflow deleted"));

        assertTrue(BuildSmellGate.removedTestCommands(null).isEmpty());
        assertTrue(BuildSmellGate.removedTestCommands("-  pytest\n+  pytest\n--- a/x").isEmpty());
        assertEquals(Map.of("x", 1), BuildSmellGate.removedTestCommands("--- x\n+++ /dev/null\n-pytest\n+pytest\n"));
        assertTrue(BuildSmellGate.isCiFile(".GitHub/Workflows/a.yml"));
        assertFalse(BuildSmellGate.isCiFile("pom.xml"));
    }

    private static GateResult run(String raw, ChangedFile... files) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(BuildSmellGate.ID, true, Map.of())), Map.of());
        return new BuildSmellGate().evaluate(new AIVContext(Paths.get("."), new Diff("main", "HEAD", List.of(files), raw), config));
    }

    private static ChangedFile added(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, content);
    }

    private static ChangedFile modified(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, content);
    }
}
