/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.revieweffort;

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

class ReviewEffortGateTest {

    @Test
    void serviceLoaderDiscoversGate() {
        boolean found = false;
        for (QualityGate gate : ServiceLoader.load(QualityGate.class)) {
            if ("review-effort".equals(gate.getId())) {
                found = true;
            }
        }
        assertTrue(found);
        assertEquals("review-effort", new ReviewEffortGate().getId());
    }

    @Test
    void bandsFromDiffTotals() {
        assertEquals("review-effort.fast-track", rule(run(Map.of(), 8, 2, file("a.java"))));
        assertEquals("review-effort.standard", rule(run(Map.of(), 40, 0, file("a.java"))));
        assertEquals("review-effort.high-effort", rule(run(Map.of(), 400, 0, file("a.java"))));
        assertEquals("review-effort.high-effort", rule(run(Map.of(), 4, 0,
                file("a"), file("b"), file("c"), file("d"), file("e"),
                file("f"), file("g"), file("h"), file("i"), file("j"),
                file("k"), file("l"), file("m"), file("n"), file("o"),
                file("p"), file("q"), file("r"), file("s"), file("t"))));
    }

    @Test
    void contentLinesAreUsedWhenDiffTotalsAreZero() {
        ChangedFile file = new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "a\nb\nc\n");
        GateResult result = run(Map.of("small_lines", 10, "small_files", 2), 0, 0, file);
        assertEquals("review-effort.fast-track", rule(result));
        assertTrue(result.getMessage().contains("4 changed lines"));
    }

    @Test
    void thresholdsAreConfigurable() {
        GateResult result = run(Map.of(
                "high_lines", 10, "high_files", 9, "small_lines", 2, "small_files", 1), 5, 0, file("a.java"));
        assertEquals("review-effort.standard", rule(result));
    }

    @Test
    void rejectsNegativeThreshold() {
        assertThrows(IllegalArgumentException.class,
                () -> run(Map.of("high_lines", -1), 1, 0, file("a.java")));
        assertThrows(IllegalArgumentException.class,
                () -> run(Map.of("small_files", "3"), 1, 0, file("a.java")));
    }

    @Test
    void missingGateUsesDefaultThresholds() {
        AIVConfig config = new AIVConfig(List.of(), Map.of());
        Diff diff = new Diff("main", "HEAD", List.of(file("a.java")), "", 8, 0, null, false);
        GateResult result = new ReviewEffortGate().evaluate(new AIVContext(Paths.get("."), diff, config));
        assertEquals("review-effort.fast-track", result.getFindings().get(0).getRuleId());
    }

    @Test
    void emptyContentDoesNotAddLines() {
        ChangedFile empty = new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "");
        ChangedFile missing = new ChangedFile("b.java", ChangedFile.ChangeType.ADDED, null);
        assertEquals(0, ReviewEffortGate.contentLines(List.of(empty, missing)));
    }

    private static String rule(GateResult result) {
        assertFalse(result.isPassed());
        assertFalse(result.blocksCi());
        return result.getFindings().get(0).getRuleId();
    }

    private static GateResult run(Map<String, Object> cfg, int added, int deleted, ChangedFile... files) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(ReviewEffortGate.ID, true, cfg)), Map.of());
        Diff diff = new Diff("main", "HEAD", List.of(files), "", added, deleted, null, false);
        return new ReviewEffortGate().evaluate(new AIVContext(Paths.get("."), diff, config));
    }

    private static ChangedFile file(String path) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, "x\n");
    }
}
