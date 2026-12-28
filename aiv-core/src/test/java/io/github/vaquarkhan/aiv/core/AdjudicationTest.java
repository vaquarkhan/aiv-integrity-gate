/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.ReviewDisposition;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator.Label;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An adjudicator can move an advisory finding off the ticket. It can do nothing else. */
class AdjudicationTest {

    private static final Function<String, String> NO_ENV = key -> null;
    private static final AIVContext CTX = new AIVContext(Path.of("."), new Diff("b", "h",
            List.of(new ChangedFile("a.py", ChangedFile.ChangeType.MODIFIED, "x")), ""), new AIVConfig(List.of(), Map.of()));

    private static Finding at(String rule, int line) {
        return Finding.atLine(rule, "a.py", line, "m");
    }

    private static FindingAdjudicator fixed(boolean enabled, Function<List<Finding>, FindingAdjudicator.Verdicts> answer,
                                            List<List<Finding>> seen) {
        return new FindingAdjudicator() {
            @Override
            public boolean enabled(AIVContext context) {
                return enabled;
            }

            @Override
            public Verdicts adjudicate(AIVContext context, List<Finding> findings) {
                seen.add(findings);
                return answer.apply(findings);
            }
        };
    }

    private static ReviewDisposition run(List<GateResult> results, List<String> notices, FindingAdjudicator... adjudicators) {
        return ReviewShapeAnalyzer.analyze(CTX, results, NO_ENV, PrFacts.EMPTY, List.of(adjudicators), notices);
    }

    @Test
    void likelyNoiseHidesAnAdvisoryFindingAndNothingElse() {
        GateResult advisory = GateResult.advisory("test-adequacy", "m", List.of(
                at("test-adequacy.assertion-free-test", 1), at("test-adequacy.assertion-free-test", 2),
                at("duplication.clone", 3)));
        List<List<Finding>> seen = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        FindingAdjudicator noiseThenReal = fixed(true,
                f -> new FindingAdjudicator.Verdicts(List.of(Label.LIKELY_NOISE, Label.LIKELY_REAL), "model m1."), seen);
        ReviewDisposition d = run(List.of(advisory, GateResult.pass("ok")), notices, noiseThenReal, noiseThenReal);

        assertEquals(2, seen.get(0).size(), "only findings the ticket would show are sent; the duplication finding is not");
        assertEquals(List.of("test-adequacy.assertion-free-test|a.py|1"), d.adjudicatedNoise());
        assertEquals(2, d.hiddenFindingCount(), "the duplication finding and the one rated noise");
        assertFalse(d.showFinding(false, at("test-adequacy.assertion-free-test", 1)));
        assertTrue(d.showFinding(false, at("test-adequacy.assertion-free-test", 2)));
        assertEquals(ReviewDisposition.NORMAL_REVIEW, d.disposition(), "the disposition is decided before any rating");
        assertEquals("[ADJUDICATION] 2 advisory findings rated, 1 moved to hidden as likely noise;"
                + " blocking findings are never rated. model m1.", notices.get(0));
        assertTrue(notices.get(1).contains("0 moved to hidden"), "a second adjudicator cannot hide the same finding twice");
    }

    @Test
    void blockingFindingsAreNeverSentAndStayVisible() {
        GateResult hard = GateResult.fail("syntax", "bad", List.of(at("syntax.parse", 1)));
        List<List<Finding>> seen = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        ReviewDisposition d = run(List.of(hard), notices,
                fixed(true, f -> new FindingAdjudicator.Verdicts(List.of(Label.LIKELY_NOISE), ""), seen));
        assertTrue(seen.isEmpty(), "nothing to rate: the adjudicator is not called");
        assertTrue(notices.isEmpty());
        assertEquals(ReviewDisposition.RETURN_TO_AUTHOR, d.disposition());
        ReviewDisposition forged = new ReviewDisposition("normal-change", ReviewDisposition.NORMAL_REVIEW, List.of(), "", 0,
                List.of(ReviewDisposition.key(at("syntax.parse", 1))));
        assertTrue(forged.showFinding(true, at("syntax.parse", 1)), "a blocking finding is shown whatever was rated");
    }

    @Test
    void disabledFailingOrMisshapenAdjudicatorsChangeNothing() {
        GateResult advisory = GateResult.advisory("test-adequacy", "m", List.of(at("test-adequacy.weakened-test", 1)));
        List<List<Finding>> seen = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        ReviewDisposition d = run(List.of(advisory), notices,
                fixed(false, f -> new FindingAdjudicator.Verdicts(List.of(Label.LIKELY_NOISE), ""), seen),
                fixed(true, f -> { throw new IllegalStateException("model down"); }, seen),
                fixed(true, f -> null, seen),
                fixed(true, f -> new FindingAdjudicator.Verdicts(null, ""), seen),
                fixed(true, f -> new FindingAdjudicator.Verdicts(List.of(Label.LIKELY_NOISE, Label.LIKELY_NOISE), ""), seen),
                fixed(true, f -> new FindingAdjudicator.Verdicts(List.of(Label.UNSURE), "unsure."), seen));
        assertTrue(d.adjudicatedNoise().isEmpty());
        assertEquals(0, d.hiddenFindingCount());
        assertEquals(5, seen.size(), "the disabled adjudicator was not called");
        assertEquals("[ADJUDICATION] ignored: adjudicator failed (IllegalStateException)", notices.get(0));
        assertEquals(3, notices.stream().filter(n -> n.contains("does not match the findings sent")).count());
    }

    @Test
    void atMostTwentyFindingsAreSentPerRun() {
        List<Finding> many = new ArrayList<>();
        for (int i = 1; i <= ReviewShapeAnalyzer.MAX_ADJUDICATED + 5; i++) {
            many.add(at("invariant.placeholder", i));
        }
        List<List<Finding>> seen = new ArrayList<>();
        run(List.of(GateResult.advisory("invariant", "m", many)), new ArrayList<>(), fixed(true, f -> null, seen));
        assertEquals(ReviewShapeAnalyzer.MAX_ADJUDICATED, seen.get(0).size());
    }
}
