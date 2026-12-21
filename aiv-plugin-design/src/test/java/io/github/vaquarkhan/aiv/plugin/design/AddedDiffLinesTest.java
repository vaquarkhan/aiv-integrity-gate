/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.design;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AddedDiffLinesTest {

    @Test
    void parsesHunksAndSkipsDeletedFiles() {
        String raw = String.join("\n",
                "+ stray before any header",
                "--- a/old.txt",
                "+++ /dev/null",
                "@@ -1 +0,0 @@",
                "-gone",
                "--- a/x/B.java",
                "+++ x/B.java",
                "+ before hunk",
                "@@ -5,3 +5,3 @@",
                " keep",
                "-removed",
                "+added",
                "\\ No newline at end of file",
                "+next");
        Map<String, List<AddedDiffLines.Line>> map = AddedDiffLines.parse(raw);
        assertEquals(List.of(new AddedDiffLines.Line(6, "added"), new AddedDiffLines.Line(7, "next")),
                map.get("x/B.java"));
        assertFalse(map.containsKey("old.txt"));
    }

    @Test
    void blankDiffYieldsNoLines() {
        assertTrue(AddedDiffLines.parse(null).isEmpty());
        assertTrue(AddedDiffLines.parse(" ").isEmpty());
    }

    @Test
    void normalizesPathSeparators() {
        assertEquals("", AddedDiffLines.norm(null));
        assertEquals("a/b", AddedDiffLines.norm("a\\b"));
    }
}
