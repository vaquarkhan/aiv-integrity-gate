/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class ReviewShapeAnalyzerTest {
    private static AIVContext ctx(int files) {
        return ctx(files, Map.of());
    }
    private static AIVContext ctx(int files, Map<String, Object> global) {
        return ctx(files, 0, global);
    }
    private static AIVContext ctx(int files, int changedLines, Map<String, Object> global) {
        List<ChangedFile> changed = new ArrayList<>();
        for (int i = 0; i < files; i++) changed.add(new ChangedFile("src/f" + i + ".java", ChangedFile.ChangeType.MODIFIED, "class X{}"));
        return new AIVContext(Path.of("."), new Diff("b", "h", changed, "", changedLines, 0, null, false),
                new AIVConfig(List.of(), global));
    }
    private static Function<String,String> env(Map<String,String> values) { return values::get; }
    private static GateResult advisory(String rule) {
        return GateResult.advisory("g", "m", List.of(Finding.atLine(rule, "a", 1, "m")));
    }

    @Test
    void hardFindingAlwaysReturnsToAuthorAndStaysVisible() {
        GateResult hard = GateResult.fail("syntax", "bad", List.of(Finding.atLine("syntax.parse", "a.java", 1, "bad")));
        var d = ReviewShapeAnalyzer.analyze(ctx(3), List.of(hard, advisory("duplication.clone")), env(Map.of()));
        assertEquals(ReviewDisposition.RETURN_TO_AUTHOR, d.disposition());
        assertEquals("normal-change", d.shape());
        assertEquals(1, d.hiddenFindingCount());
        assertTrue(d.reasons().get(0).contains("syntax.parse"));
    }

    @Test
    void recognizesAllSpecialShapes() {
        Map<String,String> expected = Map.of(
                "Rollup of 5 pull requests", "rollup",
                "rustfmt subtree update", "subtree-vendor-sync",
                "deps: upgrade npm to 11.12.1", "subtree-vendor-sync",
                "[cherry-pick] release fix", "cherry-pick-backport",
                "Merge main to feature/start-time", "branch-merge",
                "2026-08-26, Version 26.8.0", "aggregate-release");
        for (var e : expected.entrySet()) {
            var d = ReviewShapeAnalyzer.analyze(ctx(120), List.of(advisory("deadcode.x")),
                    env(Map.of("AIV_PR_TITLE", e.getKey())));
            assertEquals(e.getValue(), d.shape(), e.getKey());
            assertEquals(ReviewDisposition.WAITING_ON_CI, d.disposition());
            assertEquals(1, d.hiddenFindingCount());
        }
        assertEquals("subtree-vendor-sync", ReviewShapeAnalyzer.analyze(ctx(2), List.of(),
                env(Map.of("AIV_PR_LABELS", "vendor-sync"))).shape());
        assertEquals("cherry-pick-backport", ReviewShapeAnalyzer.analyze(ctx(2), List.of(),
                env(Map.of("AIV_PR_LABELS", "backport"))).shape());
    }

    @Test
    void identifiesContaminatedBranchesFromIndependentFacts() {
        var huge = ReviewShapeAnalyzer.analyze(ctx(563), List.of(advisory("cohesion.areas")),
                env(Map.of("AIV_PR_TITLE", "Fix guard")));
        assertEquals("contaminated-branch", huge.shape());
        assertEquals(ReviewDisposition.RETURN_TO_AUTHOR, huge.disposition());
        assertTrue(huge.nextStep().contains("clean branch"));
        var focused = ReviewShapeAnalyzer.analyze(ctx(115), List.of(),
                env(Map.of("AIV_PR_BODY", "A focused fix. Files Changed: one source file")));
        assertEquals("contaminated-branch", focused.shape());
        var refactor = ReviewShapeAnalyzer.analyze(ctx(143), List.of(),
                env(Map.of("AIV_PR_TITLE", "Move utility classes into internal module")));
        assertEquals("normal-change", refactor.shape());
    }

    @Test
    void duplicateAndQueueLimitBecomeTriagePolicy() {
        for (Map<String,String> values : List.of(Map.of("AIV_PR_DUPLICATE", "yes"),
                Map.of("AIV_PR_LABELS", "bug,duplicate"), Map.of("AIV_PR_OPEN_PRS_OVER_LIMIT", "1"))) {
            var d = ReviewShapeAnalyzer.analyze(ctx(1), List.of(), env(values));
            assertEquals(ReviewDisposition.TRIAGE_POLICY, d.disposition());
            assertFalse(d.reasons().isEmpty());
        }
    }

    @Test
    void normalAndDeepReviewUseSizeAndRoutingSignals() {
        var normal = ReviewShapeAnalyzer.analyze(ctx(1), List.of(advisory("pr-metadata.title-prefix")), null);
        assertEquals(ReviewDisposition.NORMAL_REVIEW, normal.disposition());
        assertEquals("1 changed file", normal.reasons().get(0));
        assertEquals(1, normal.hiddenFindingCount());
        var many = ReviewShapeAnalyzer.analyze(ctx(51), List.of(), env(Map.of()));
        assertEquals(ReviewDisposition.DEEP_REVIEW, many.disposition());
        assertEquals("51 changed files", many.reasons().get(0));
        assertEquals(ReviewDisposition.NORMAL_REVIEW,
                ReviewShapeAnalyzer.analyze(ctx(2, 150, Map.of()), List.of(), env(Map.of())).disposition());
        assertEquals(ReviewDisposition.DEEP_REVIEW,
                ReviewShapeAnalyzer.analyze(ctx(2, 151, Map.of()), List.of(), env(Map.of())).disposition());
        var oneSignal = ReviewShapeAnalyzer.analyze(ctx(2), List.of(advisory("cohesion.areas")), env(Map.of()));
        assertEquals(ReviewDisposition.NORMAL_REVIEW, oneSignal.disposition());
        var routed = ReviewShapeAnalyzer.analyze(ctx(2), List.of(advisory("deadcode.commented-out-block"),
                advisory("review-effort.large"), advisory("other.rule")), env(Map.of()));
        assertEquals(ReviewDisposition.DEEP_REVIEW, routed.disposition());
        assertTrue(routed.reasons().stream().anyMatch(s -> s.contains("deadcode")));
        assertEquals(3, routed.hiddenFindingCount());
    }

    @Test
    void trustedConfigControlsSizeAndSignalRouting() {
        Map<String, Object> custom = Map.of("review_router", Map.of(
                "deep_review_files", 200,
                "deep_review_lines", 1000,
                "contaminated_files", 500,
                "focused_contaminated_files", 150,
                "min_routing_signals", 3));
        assertEquals(ReviewDisposition.NORMAL_REVIEW,
                ReviewShapeAnalyzer.analyze(ctx(120, custom), List.of(), env(Map.of())).disposition());
        assertEquals("normal-change", ReviewShapeAnalyzer.analyze(ctx(120, custom), List.of(),
                env(Map.of("AIV_PR_BODY", "a focused change"))).shape());
        assertEquals("contaminated-branch", ReviewShapeAnalyzer.analyze(ctx(151, custom), List.of(),
                env(Map.of("AIV_PR_BODY", "a focused change"))).shape());
        assertEquals(ReviewDisposition.DEEP_REVIEW,
                ReviewShapeAnalyzer.analyze(ctx(201, custom), List.of(), env(Map.of())).disposition());
        ReviewDisposition lineHeavy = ReviewShapeAnalyzer.analyze(ctx(2, 1001, custom), List.of(), env(Map.of()));
        assertEquals(ReviewDisposition.DEEP_REVIEW, lineHeavy.disposition());
        assertTrue(lineHeavy.reasons().contains("1001 changed lines"));
        assertEquals(ReviewDisposition.NORMAL_REVIEW,
                ReviewShapeAnalyzer.analyze(ctx(2, 1000, custom), List.of(), env(Map.of())).disposition());
        assertEquals(ReviewDisposition.NORMAL_REVIEW, ReviewShapeAnalyzer.analyze(ctx(2, custom), List.of(
                advisory("cohesion.areas"), advisory("density.large")), env(Map.of())).disposition());
        assertEquals(ReviewDisposition.DEEP_REVIEW, ReviewShapeAnalyzer.analyze(ctx(2, custom), List.of(
                advisory("cohesion.areas"), advisory("density.large"), advisory("deadcode.x")), env(Map.of())).disposition());

        Map<String, Object> noSize = Map.of("review_router", Map.of("size_routing", false));
        assertEquals(ReviewDisposition.NORMAL_REVIEW,
                ReviewShapeAnalyzer.analyze(ctx(1000, noSize), List.of(), env(Map.of())).disposition());
        assertEquals(ReviewDisposition.DEEP_REVIEW, ReviewShapeAnalyzer.analyze(ctx(1000, noSize), List.of(
                advisory("cohesion.areas"), advisory("density.large")), env(Map.of())).disposition());
    }

    @Test
    void malformedRoutingPolicyIsRejected() {
        List<Map<String, Object>> policies = new ArrayList<>();
        policies.add(Map.of("deep_review_files", 0));
        policies.add(Map.of("deep_review_lines", 0));
        policies.add(Map.of("contaminated_files", -1));
        policies.add(Map.of("focused_contaminated_files", 0));
        policies.add(Map.of("min_routing_signals", 0));
        policies.add(Map.of("deep_review_files", "fifty"));
        policies.add(Map.of("size_routing", "yes"));
        policies.add(Map.of("focused_contaminated_files", 301, "contaminated_files", 300));
        for (Map<String, Object> policy : policies) {
            AIVContext context = ctx(1, Map.of("review_router", policy));
            assertThrows(IllegalArgumentException.class,
                    () -> ReviewShapeAnalyzer.analyze(context, List.of(), env(Map.of())), policy.toString());
        }
        assertEquals(50, ReviewShapeAnalyzer.Policy.from(ctx(1, Map.of("review_router", "not-a-map"))).deepReviewFiles());
    }

    @Test
    void falseFlagsDoNotTriggerQueuePolicy() {
        var d = ReviewShapeAnalyzer.analyze(ctx(2), List.of(), env(Map.of(
                "AIV_PR_DUPLICATE", "false", "AIV_PR_OPEN_PRS_OVER_LIMIT", "no")));
        assertEquals(ReviewDisposition.NORMAL_REVIEW, d.disposition());
    }
}
