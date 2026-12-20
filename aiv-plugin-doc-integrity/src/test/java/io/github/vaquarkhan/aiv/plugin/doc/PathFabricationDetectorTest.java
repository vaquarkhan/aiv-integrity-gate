/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.doc;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathFabricationDetectorTest {

    private AIVContext context(Path workspace, List<ChangedFile> files) {
        var diff = new Diff("main", "HEAD", files, "", 0, 0, null, false);
        var config = new AIVConfig(List.of(), Map.of());
        return new AIVContext(workspace, diff, config);
    }

    private PathFabricationDetector detector(AIVContext ctx) {
        return new PathFabricationDetector(ctx);
    }

    @Test
    void returnsNullForNullContent() {
        var ctx = context(Path.of("."), List.of());
        var d = detector(ctx);
        assertNull(d.validate("README.md", null));
    }

    @Test
    void returnsNullWhenPathAppearsInOtherFile() {
        var ctx = context(Path.of("."), List.of(
                new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "See src/main/docs"),
                new ChangedFile("Foo.java", ChangedFile.ChangeType.ADDED, "path src/main/docs")
        ));
        var d = detector(ctx);
        assertNull(d.validate("README.md", "See src/main/docs for details"));
    }

    @Test
    void returnsNullWhenPathAppearsInWorkspaceBlob(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("notes"));
        Files.writeString(dir.resolve("notes/context.txt"), "deploy path: tools/deploy.sh");
        var ctx = context(dir, List.of(
                new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "Run tools/deploy.sh from repo root")
        ));
        var d = detector(ctx);
        assertNull(d.validate("README.md", "Run tools/deploy.sh from repo root"));
    }

    @Test
    void failsWhenPathOnlyInCurrentDocAndNotElsewhere(@TempDir Path dir) {
        var ctx = context(dir, List.of(
                new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "Setup at ~/.virtualenvs/pyspark")
        ));
        var d = detector(ctx);
        String result = d.validate("README.md", "Setup at ~/.virtualenvs/pyspark");
        assertNotNull(result);
        assert result.contains("virtualenvs");
    }

    @Test
    void failsWhenPathIsMissingFromOtherChangedFiles(@TempDir Path dir) {
        var ctx = context(dir, List.of(
                new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "Refer to scripts/future-tool.sh"),
                new ChangedFile("docs/guide.md", ChangedFile.ChangeType.MODIFIED, "General docs without file paths"),
                new ChangedFile("src/App.java", ChangedFile.ChangeType.MODIFIED, "class App {}")
        ));
        var d = detector(ctx);
        String result = d.validate("README.md", "Refer to scripts/future-tool.sh");
        assertNotNull(result);
        assert result.contains("future-tool.sh");
    }

    @Test
    void failsForProseFilenameWithExtension(@TempDir Path dir) {
        var ctx = context(dir, List.of(
                new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "Run totally-fabricated.sh before deploy.")
        ));
        var d = detector(ctx);
        String result = d.validate("README.md", "Run totally-fabricated.sh before deploy.");
        assertNotNull(result);
        assert result.contains("totally-fabricated.sh");
    }

    @Test
    void returnsNullForShortPaths() {
        var ctx = context(Path.of("."), List.of());
        var d = detector(ctx);
        assertNull(d.validate("README.md", "See a/b"));
    }

    @Test
    void returnsNullForHttpPaths() {
        var ctx = context(Path.of("."), List.of());
        var d = detector(ctx);
        assertNull(d.validate("README.md", "Visit https://example.com/path"));
    }

    @Test
    void completesWhenWorkspacePathIsMissing(@TempDir Path dir) {
        Path missing = dir.resolve("no-such-workspace");
        var ctx = context(missing, List.of());
        var d = detector(ctx);
        assertNull(d.validate("README.md", "plain text no path pattern match"));
    }

    @Test
    void skipsUnencodedFilesDuringRepoWalk(@TempDir Path dir) throws Exception {
        Path bad = dir.resolve("bad-utf8.md");
        Files.write(bad, new byte[]{(byte) 0x80, (byte) 0xFF});
        var ctx = context(dir, List.of());
        var d = detector(ctx);
        assertNull(d.validate("README.md", "no embedded repo path here"));
    }

    @Test
    void vcsAndBuildDirectoriesDoNotUseTheScanBudget(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".git/objects"));
        Files.createDirectories(dir.resolve("target"));
        for (int i = 0; i < 5; i++) {
            Files.writeString(dir.resolve(".git/objects/note" + i + ".txt"), "git/internal" + i + ".txt");
            Files.writeString(dir.resolve("target/out" + i + ".txt"), "target/generated" + i + ".txt");
        }
        Files.createDirectories(dir.resolve("lab/docs"));
        Files.writeString(dir.resolve("lab/README.md"), "See docs/retention.md");
        Files.writeString(dir.resolve("lab/docs/image.png"), "docs/binary.md");

        Set<String> mentions = PathFabricationDetector.walkWorkspace(dir, 1);
        assertTrue(mentions.contains("docs/retention.md"));
        assertFalse(mentions.stream().anyMatch(m -> m.contains("internal") || m.contains("generated")));
        assertFalse(mentions.contains("docs/binary.md"));
    }

    @Test
    void walkStopsAtTheFileBudget(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.md"), "see one/first.md");
        Files.writeString(dir.resolve("b.md"), "see two/second.md");
        assertEquals(1, PathFabricationDetector.walkWorkspace(dir, 1).size());
        assertTrue(PathFabricationDetector.walkWorkspace(dir, 0).isEmpty());
    }

    @Test
    void extractPathLikeTokensHandlesNullInput() throws Exception {
        Method m = PathFabricationDetector.class.getDeclaredMethod("extractPathLikeTokens", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<String> tokens = (Set<String>) m.invoke(null, (Object) null);
        assertTrue(tokens.isEmpty());
    }
}
