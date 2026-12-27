/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.invariant;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplyPatchArtifactTest {

    private static GateResult eval(String path, String content) {
        Diff diff = new Diff("b", "h", List.of(new ChangedFile(path, ChangedFile.ChangeType.ADDED, content)), "");
        return new InvariantGate().evaluate(new AIVContext(Paths.get("."), diff, new AIVConfig(List.of(), Map.of())));
    }

    @Test
    void beginAndEndPatchAreDetected() {
        GateResult r = eval("src/A.java", "class A {}\n*** Begin Patch\n*** End Patch\n");
        assertFalse(r.isPassed());
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.ai-edit-artifact".equals(f.getRuleId())));
    }

    @Test
    void updateAddDeleteFileLinesAreDetected() {
        assertFalse(eval("src/A.java", "*** Update File: src/A.java\n").isPassed());
        assertFalse(eval("src/A.java", "*** Add File: src/B.java\n").isPassed());
        assertFalse(eval("src/A.java", "*** Delete File: src/C.java\n").isPassed());
    }

    @Test
    void javadocStarsAndExpressionsAreNotEnvelopes() {
        assertTrue(eval("src/A.java", "/**\n *** not a patch envelope\n */\nclass A { int n = 2 *** 3; }\n").isPassed());
    }

    @Test
    void markdownProseIsNotScannedAsCode() {
        assertTrue(eval("README.md", "*** Begin Patch\n").isPassed());
    }
}
