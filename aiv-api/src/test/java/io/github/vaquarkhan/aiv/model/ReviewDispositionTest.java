/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReviewDispositionTest {
    @Test
    void roundTripsThroughNoticeAndMap() {
        var d = new ReviewDisposition("rollup", ReviewDisposition.WAITING_ON_CI,
                List.of("title indicates rollup"), "wait for CI", 12);
        var got = ReviewDisposition.fromNotices(List.of("plain", d.toNotice())).orElseThrow();
        assertEquals("rollup", got.shape());
        assertEquals(ReviewDisposition.WAITING_ON_CI, got.disposition());
        assertEquals(List.of("title indicates rollup"), got.reasons());
        assertEquals("wait for CI", got.nextStep());
        assertEquals(12, got.hiddenFindingCount());
        assertEquals("rollup", got.toMap().get("shape"));
    }

    @Test
    void visibilityKeepsHardAndOnlyHighSignalAdvisoriesForReviewLanes() {
        var normal = new ReviewDisposition("normal-change", ReviewDisposition.NORMAL_REVIEW, List.of(), "review", 2);
        assertTrue(normal.showFinding(true, "anything"));
        assertTrue(normal.showFinding(false, "test-adequacy.weakened-test"));
        assertTrue(normal.showFinding(false, "dependency.unresolved-python-import"));
        assertFalse(normal.showFinding(false, "duplication.clone"));
        assertFalse(normal.showFinding(false, (String) null));
        for (String disposition : List.of(ReviewDisposition.RETURN_TO_AUTHOR, ReviewDisposition.WAITING_ON_CI,
                ReviewDisposition.TRIAGE_POLICY)) {
            var routed = new ReviewDisposition("x", disposition, null, null, 0);
            assertTrue(routed.showFinding(true, "syntax.parse"));
            assertFalse(routed.showFinding(false, "test-adequacy.weakened-test"));
        }
    }

    @Test
    void invalidInputsAndMalformedNoticesAreIgnored() {
        assertThrows(IllegalArgumentException.class,
                () -> new ReviewDisposition("", "x", List.of(), "", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ReviewDisposition("x", "", List.of(), "", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ReviewDisposition("x", "y", List.of(), "", -1));
        assertTrue(ReviewDisposition.fromNotices(null).isEmpty());
        assertTrue(ReviewDisposition.fromNotices(List.of("x", ReviewDisposition.NOTICE_PREFIX + "not-json",
                ReviewDisposition.NOTICE_PREFIX + "{}" )).isEmpty());
        var first = new ReviewDisposition("a", ReviewDisposition.NORMAL_REVIEW, List.of(), "", 0);
        var last = new ReviewDisposition("b", ReviewDisposition.DEEP_REVIEW, List.of(), "", 0);
        assertEquals("b", ReviewDisposition.fromNotices(List.of(first.toNotice(), last.toNotice())).orElseThrow().shape());
    }
}
