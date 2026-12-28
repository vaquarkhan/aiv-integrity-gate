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

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** prometheus/prometheus#19024: upstream placeholder markers in a vendor sync must not block the PR. */
class VendoredPlaceholderTest {

    private static GateResult run(String path, String source) {
        return new InvariantGate().evaluate(new AIVContext(Path.of("."),
                new Diff("b", "h", List.of(new ChangedFile(path, ChangedFile.ChangeType.ADDED, source)), ""),
                new AIVConfig(List.of(), Map.of())));
    }

    @Test
    void vendoredPlaceholderIsAdvisoryInsideAMixedBlockingResult() {
        for (String path : List.of("vendor/github.com/upstream/x.go", "third_party/lib/x.cc", "third-party/lib/x.cc",
                "deps/v8/x.js", "nested/vendor/lib/x.py")) {
            GateResult r = run(path, "// FIXME: upstream work\n");
            assertFalse(r.isPassed(), path);
            assertTrue(r.blocksCi(), "the gate result is mixed; the orchestrator splits advisory rules");
            assertEquals("invariant.placeholder-vendored", r.getFindings().get(0).getRuleId());
            assertEquals(java.util.Set.of("invariant.placeholder-vendored"), r.getAdvisoryRules());
            assertTrue(r.getMessage().contains("advisory only"));
            assertTrue(InvariantGate.isVendoredPath(path));
        }
    }

    @Test
    void markerTextInsideStringsDoesNotBecomeAnInvariant() {
        String source = """
                class MarkerExamples {
                  String a = "// FIXME: example";
                  String b = "*** Begin Patch\\n*** End Patch";
                  String c = "Co-authored-by: bot <bot@example.test>";
                  String d = "<<<<<<< HEAD\\nx\\n=======\\ny\\n>>>>>>> branch";
                }
                """;
        GateResult result = run("src/test/java/MarkerExamples.java", source);
        assertTrue(result.isPassed(), result.getMessage());
        String masked = CodeMasker.maskStrings("A.java", "String s=\"// FIXME\"; // FIXME real\n");
        assertFalse(masked.contains("FIXME\""), masked);
        assertTrue(masked.contains("// FIXME real"), masked);
        assertEquals(source.length(), CodeMasker.maskStrings("A.java", source).length());
        assertTrue(CodeMasker.maskStrings("a.py", "x='FIXME' # FIXME\n").contains("# FIXME"));
        assertTrue(CodeMasker.maskStrings("a.kt", "val x=\"\"\"FIXME\"\"\" // FIXME\n").contains("// FIXME"));
    }

    @Test
    void editArtifactsInsideStringsBlockOnlyProductionFiles() {
        String source = "MSG = \"as an AI \" + \"language model\"\n";
        assertTrue(run("src/app.py", source).isPassed());
        source = "MSG = \"as an AI " + "language model I suggest\"\n";
        GateResult production = run("src/app.py", source);
        assertFalse(production.isPassed());
        assertTrue(production.blocksCi());
        assertEquals("invariant.ai-edit-artifact", production.getFindings().get(0).getRuleId());
        assertTrue(run("tests/test_app.py", source).isPassed());
        GateResult comment = run("tests/test_app.py", "# " + source);
        assertFalse(comment.isPassed());
        assertEquals("invariant.ai-edit-artifact", comment.getFindings().get(0).getRuleId());

        String diff = "diff --git a/src/app.py b/src/app.py\n"
                + "--- a/src/app.py\n+++ b/src/app.py\n"
                + "@@ -1,2 +1,3 @@\n X = 1\n+" + source + " Y = 2\n";
        Diff modified = new Diff("b", "h", List.of(new ChangedFile("src/app.py",
                ChangedFile.ChangeType.MODIFIED, "X = 1\n" + source + "Y = 2\n")), diff);
        GateResult result = new InvariantGate().evaluate(new AIVContext(Path.of("."), modified,
                new AIVConfig(List.of(), Map.of())));
        assertFalse(result.isPassed());
        assertEquals("invariant.ai-edit-artifact", result.getFindings().get(0).getRuleId());
    }

    @Test
    void applicationPlaceholderStillBlocksAndOtherVendorDefectsStillBlock() {
        GateResult application = run("src/app.py", "# FIXME: implement this\n");
        assertEquals("invariant.placeholder", application.getFindings().get(0).getRuleId());
        assertFalse(application.getAdvisoryRules().contains("invariant.placeholder"));

        GateResult artifact = run("vendor/upstream/x.py", "*** Begin Patch\n*** End Patch\n");
        assertTrue(artifact.getFindings().stream().anyMatch(f -> "invariant.ai-edit-artifact".equals(f.getRuleId())));
        assertFalse(artifact.getAdvisoryRules().contains("invariant.ai-edit-artifact"));
        assertFalse(InvariantGate.isVendoredPath("src/vendorized/App.java"));
        assertFalse(InvariantGate.isVendoredPath(null));
    }
}
