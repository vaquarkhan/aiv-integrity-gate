/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.model;

import io.github.vaquarkhan.aiv.port.FindingAdjudicator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Findings an adjudicator rated likely noise travel with the disposition and are hidden from the ticket only. */
class ReviewDispositionAdjudicationTest {

    private static final Finding NOISE = Finding.atLine("test-adequacy.weakened-test", "a.py", 4, "m");
    private static final Finding KEPT = Finding.atLine("test-adequacy.weakened-test", "a.py", 9, "m");

    @Test
    void ratedNoiseIsHiddenAndSurvivesTheNoticeRoundTrip() {
        ReviewDisposition d = new ReviewDisposition("normal-change", ReviewDisposition.NORMAL_REVIEW, List.of("r"), "next", 1,
                List.of(ReviewDisposition.key(NOISE)));
        assertEquals("test-adequacy.weakened-test|a.py|4", ReviewDisposition.key(NOISE));
        assertFalse(d.showFinding(false, NOISE));
        assertTrue(d.showFinding(false, KEPT));
        assertTrue(d.showFinding(true, NOISE), "a blocking finding is always shown");
        assertFalse(d.showFinding(false, Finding.atLine("duplication.clone", "a.py", 1, "m")));
        assertEquals(List.of("test-adequacy.weakened-test|a.py|4"), d.toMap().get("adjudicated_noise"));

        ReviewDisposition back = ReviewDisposition.fromNotices(List.of(d.toNotice())).orElseThrow();
        assertEquals(d.adjudicatedNoise(), back.adjudicatedNoise());
        assertFalse(back.showFinding(false, NOISE));
    }

    @Test
    void withoutRatingsTheReportShapeIsUnchanged() {
        ReviewDisposition plain = new ReviewDisposition("normal-change", ReviewDisposition.NORMAL_REVIEW, List.of(), "", 0);
        assertFalse(plain.toMap().containsKey("adjudicated_noise"));
        assertTrue(plain.adjudicatedNoise().isEmpty());
        assertTrue(new ReviewDisposition("normal-change", ReviewDisposition.NORMAL_REVIEW, List.of(), "", 0, null)
                .adjudicatedNoise().isEmpty());
        assertTrue(ReviewDisposition.fromNotices(List.of(plain.toNotice())).orElseThrow().adjudicatedNoise().isEmpty());
        assertEquals(3, FindingAdjudicator.Label.values().length);
        assertEquals(1, new FindingAdjudicator.Verdicts(List.of(FindingAdjudicator.Label.UNSURE), "s").labels().size());
    }
}
