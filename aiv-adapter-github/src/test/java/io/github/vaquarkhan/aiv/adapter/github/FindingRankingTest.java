/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import io.github.vaquarkhan.aiv.model.Finding;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FindingRankingTest {

    @Test
    void fixFirstListsHardRulesBeforeAdvisoryAndCapsFiles() {
        List<GithubPrDeterministicFindingsPublisher.SelectedFinding> selected = List.of(
                sel("dup", false, "duplication.clone", "a.py"),
                sel("inv", true, "invariant.placeholder", "b.py"),
                sel("inv", true, "invariant.placeholder", "c.py"),
                sel("inv", true, "invariant.placeholder", "d.py"),
                sel("inv", true, "invariant.placeholder", "e.py"));
        String text = GithubPrDeterministicFindingsPublisher.topIssues(selected);
        assertTrue(text.startsWith("**Fix first:**"), text);
        assertTrue(text.indexOf("invariant.placeholder") < text.indexOf("duplication.clone"), text);
        assertTrue(text.contains("`b.py`"), text);
        assertFalse(text.contains("`e.py`"), text);
        assertEquals("", GithubPrDeterministicFindingsPublisher.topIssues(List.of(selected.get(0))));
        assertEquals("", GithubPrDeterministicFindingsPublisher.topIssues(null));
    }

    @Test
    void fixFirstStopsAfterFiveRules() {
        List<GithubPrDeterministicFindingsPublisher.SelectedFinding> selected = List.of(
                sel("a", true, "rule.one", "a1.py"),
                sel("a", true, "rule.one", "a2.py"),
                sel("a", true, "rule.one", "a3.py"),
                sel("a", true, "rule.one", "a4.py"),
                sel("a", true, "rule.one", "a5.py"),
                sel("a", true, "rule.one", "a6.py"),
                sel("b", true, "rule.two", "b1.py"),
                sel("b", true, "rule.two", "b2.py"),
                sel("b", true, "rule.two", "b3.py"),
                sel("b", true, "rule.two", "b4.py"),
                sel("b", true, "rule.two", "b5.py"),
                sel("c", true, "rule.three", "c1.py"),
                sel("c", true, "rule.three", "c2.py"),
                sel("c", true, "rule.three", "c3.py"),
                sel("c", true, "rule.three", "c4.py"),
                sel("d", true, "rule.four", "d1.py"),
                sel("d", true, "rule.four", "d2.py"),
                sel("d", true, "rule.four", "d3.py"),
                sel("e", true, "rule.five", "e1.py"),
                sel("e", true, "rule.five", "e2.py"),
                sel("f", true, "rule.six", "f.py"),
                sel("g", false, "rule.seven", "g.py"));
        String text = GithubPrDeterministicFindingsPublisher.topIssues(selected);
        assertTrue(text.contains("`rule.one`"), text);
        assertTrue(text.contains("`rule.five`"), text);
        assertFalse(text.contains("`rule.six`"), text);
        assertFalse(text.contains("`rule.seven`"), text);
    }

    @Test
    void inlineCommentsPostHardFindingsFirstAndCapEachRuleAtFive() {
        List<GithubPrReviewCommentsPublisher.Ranked> ranked = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            ranked.add(new GithubPrReviewCommentsPublisher.Ranked(
                    Finding.atLine("duplication.clone", "soft" + i + ".py", 1, "clone"), false));
        }
        ranked.add(new GithubPrReviewCommentsPublisher.Ranked(
                Finding.atLine("invariant.merge-conflict", "hard.py", 1, "conflict"), true));
        List<Finding> order = GithubPrReviewCommentsPublisher.rank(ranked);
        assertEquals("invariant.merge-conflict", order.get(0).getRuleId());
        assertEquals("soft0.py", order.get(1).getFilePath());
        assertEquals("soft4.py", order.get(5).getFilePath());
        assertEquals("soft5.py", order.get(6).getFilePath());
    }

    @Test
    void oneRuleStillKeepsEveryFinding() {
        List<GithubPrReviewCommentsPublisher.Ranked> ranked = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            ranked.add(new GithubPrReviewCommentsPublisher.Ranked(
                    Finding.atLine("invariant.placeholder", "f" + i + ".py", 1, "x"), true));
        }
        List<Finding> order = GithubPrReviewCommentsPublisher.rank(ranked);
        assertEquals(7, order.size());
        assertEquals("f5.py", order.get(5).getFilePath());
        assertEquals("f6.py", order.get(6).getFilePath());
    }

    private static GithubPrDeterministicFindingsPublisher.SelectedFinding sel(
            String gate, boolean blocks, String rule, String file) {
        return new GithubPrDeterministicFindingsPublisher.SelectedFinding(
                gate, blocks, Finding.atLine(rule, file, 1, "m"));
    }
}
