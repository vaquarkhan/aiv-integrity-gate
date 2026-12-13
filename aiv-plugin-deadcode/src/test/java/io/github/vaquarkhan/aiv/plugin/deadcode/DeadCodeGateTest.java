/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.deadcode;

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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeadCodeGateTest {

    private static final String BLOCK = """
            // int old = legacy(x);
            // old = old * rate;
            // return old;
            return 1;
            """;

    @Test
    void serviceLoaderDiscoversGate() {
        boolean found = false;
        for (QualityGate gate : ServiceLoader.load(QualityGate.class)) {
            if ("deadcode".equals(gate.getId())) {
                found = true;
            }
        }
        assertTrue(found);
        assertEquals("deadcode", new DeadCodeGate().getId());
    }

    @Test
    void flagsCommentedOutBlockOnAddedFile() {
        GateResult result = run(Map.of(), "", added("Invoice.java", BLOCK));
        assertFalse(result.isPassed());
        assertFalse(result.blocksCi());
        assertEquals(1, result.getFindings().size());
        assertEquals(DeadCodeGate.RULE, result.getFindings().get(0).getRuleId());
        assertEquals(1, result.getFindings().get(0).getStartLine());
    }

    @Test
    void ignoresProseTodoShebangUrlAndJavadoc() {
        String content = """
                #!/usr/bin/env python
                # Compute the invoice total.
                # TODO: ask the reviewer
                # https://example.invalid/docs
                /**
                 * @param total the amount
                 */
                return total;
                """;
        assertTrue(run(Map.of(), "", added("a.py", content)).isPassed());
    }

    @Test
    void minLinesIsConfigurable() {
        String two = """
                // return old;
                // return next;
                """;
        assertTrue(run(Map.of("min_lines", 3), "", added("a.java", two)).isPassed());
        assertFalse(run(Map.of("min_lines", 2), "", added("a.java", two)).isPassed());
    }

    @Test
    void modifiedFileUsesAddedLinesOnly() {
        String content = """
                // return old;
                // return next;
                // return last;
                int keep = 1;
                """;
        String raw = """
                +++ b/a.java
                @@ -1,1 +1,4 @@
                +// return old;
                +// return next;
                 int keep = 1;
                """;
        assertTrue(run(Map.of(), raw, modified("a.java", content)).isPassed());
        String rawAll = """
                +++ b/a.java
                @@ -1,0 +1,3 @@
                +// return old;
                +// return next;
                +// return last;
                """;
        GateResult hit = run(Map.of(), rawAll, modified("a.java", content));
        assertFalse(hit.isPassed());
        assertEquals(1, hit.getFindings().get(0).getStartLine());
    }

    @Test
    void skipsDeletedAndModifiedFilesWhenDiffIsMissing() {
        ChangedFile deleted = new ChangedFile("gone.java", ChangedFile.ChangeType.DELETED, BLOCK);
        ChangedFile modified = modified("keep.java", BLOCK);
        assertTrue(run(Map.of(), "", deleted, modified).isPassed());
    }

    @Test
    void blockCommentRunAndTrailingRun() {
        String content = """
                /*
                 * return old;
                 * return next;
                 * return last;
                 */
                """;
        assertFalse(run(Map.of(), "", added("a.java", content)).isPassed());
    }

    @Test
    void rejectsBadMinLines() {
        assertThrows(IllegalArgumentException.class, () -> run(Map.of("min_lines", 0), "", added("a.java", BLOCK)));
        assertThrows(IllegalArgumentException.class, () -> run(Map.of("min_lines", "3"), "", added("a.java", BLOCK)));
    }

    @Test
    void nullContentAndShortRunPass() {
        ChangedFile empty = new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, null);
        ChangedFile deleted = new ChangedFile("gone.java", ChangedFile.ChangeType.DELETED, BLOCK);
        assertTrue(run(Map.of(), "", empty, deleted).isPassed());
        assertTrue(run(Map.of(), "", added("a.java", "// return old;\n")).isPassed());
    }

    @Test
    void trailingCommentedRunAndSingleLineBlockComment() {
        String trailing = "int keep = 1;\n// return old;\n// return next;\n// return last;";
        GateResult hit = run(Map.of(), "", added("a.java", trailing));
        assertFalse(hit.isPassed());
        assertEquals(2, hit.getFindings().get(0).getStartLine());
        assertTrue(run(Map.of("min_lines", 1), "", added("a.java", "/* return old; */\n")).isPassed() == false);
    }

    @Test
    void deletedDiffPathAndMissingGateConfig() {
        String raw = "+++ /dev/null\n@@ -1,1 +0,0 @@\n-int gone = 1;\n+++ b/a.java\nindex 111..222\n@@ -0,0 +1,1 @@\n+int keep = 1;\n";
        ChangedFile deleted = new ChangedFile("gone.java", ChangedFile.ChangeType.DELETED, BLOCK);
        AIVConfig config = new AIVConfig(List.of(), Map.of());
        GateResult result = new DeadCodeGate().evaluate(new AIVContext(
                Paths.get("."), new Diff("main", "HEAD", List.of(deleted, added("a.java", "int keep = 1;\n")), raw), config));
        assertTrue(result.isPassed());
        assertTrue(DeadCodeGate.addedLines(raw).containsKey("a.java"));
        assertTrue(DeadCodeGate.addedLines(null).isEmpty());
        assertTrue(DeadCodeGate.addedLines("   ").isEmpty());
    }

    private static GateResult run(Map<String, Object> cfg, String raw, ChangedFile... files) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(DeadCodeGate.ID, true, cfg)), Map.of());
        Diff diff = new Diff("main", "HEAD", List.of(files), raw);
        return new DeadCodeGate().evaluate(new AIVContext(Paths.get("."), diff, config));
    }

    private static ChangedFile added(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, content);
    }

    private static ChangedFile modified(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, content);
    }
}
