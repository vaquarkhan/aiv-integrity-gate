/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.plugin.invariant;

import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AddedLineIndexTest {

    @Test
    void markerOnAddedLineUsesDiffAndFallsBackWhenFileIsAbsent() {
        Pattern marker = Pattern.compile("FIXME");
        AddedLineIndex empty = AddedLineIndex.fromRawDiff("");
        assertTrue(empty.markerOnAddedLine("a.java", "// FIXME", marker));
        assertFalse(empty.markerOnAddedLine("a.java", "// clean", marker));

        AddedLineIndex diff = AddedLineIndex.fromRawDiff(
                "--- a/a.java\n+++ b/a.java\n@@ -1 +1 @@\n-old\n+// FIXME new\n");
        assertTrue(diff.markerOnAddedLine("a.java", "// FIXME new", marker));

        AddedLineIndex clean = AddedLineIndex.fromRawDiff(
                "--- a/a.java\n+++ b/a.java\n@@ -1 +1 @@\n-old\n+// clean\n");
        assertFalse(clean.markerOnAddedLine("a.java", "// FIXME old\n// clean", marker));
    }
}
