/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.ReviewDisposition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A fork pull request has a read-only token: the ticket goes to the job summary and the job does not fail. */
class GithubStepSummaryTest {

    private static AIVResult result(boolean passed, String... extraNotices) {
        GateResult hard = GateResult.fail("syntax", "bad", List.of(Finding.atLine("syntax.parse", "a.ts", 3, "Does not parse")));
        List<String> notices = new java.util.ArrayList<>(List.of(new ReviewDisposition("normal-change",
                passed ? ReviewDisposition.NORMAL_REVIEW : ReviewDisposition.RETURN_TO_AUTHOR,
                List.of("blocking finding: syntax.parse"), "Fix the blocking findings and push again.", 0).toNotice()));
        notices.addAll(List.of(extraNotices));
        return new AIVResult(passed, passed ? List.of(GateResult.pass("syntax")) : List.of(hard), notices);
    }

    @Test
    void writesTheTicketToTheJobSummary(@TempDir Path dir) throws Exception {
        Path summary = dir.resolve("summary.md");
        Files.writeString(summary, "earlier step\n");
        assertTrue(GithubStepSummary.write(result(false), k -> "GITHUB_STEP_SUMMARY".equals(k) ? " " + summary + " " : null));
        String text = Files.readString(summary);
        assertTrue(text.startsWith("earlier step\n"), "appended, not overwritten");
        assertTrue(text.contains("## AIV review ticket"));
        assertTrue(text.contains("`RETURN_TO_AUTHOR`"));
        assertTrue(text.contains("`a.ts:3`"));
    }

    @Test
    void doesNothingOutsideActionsAndNeverFails(@TempDir Path dir) {
        assertFalse(GithubStepSummary.write(result(true), k -> null));
        assertFalse(GithubStepSummary.write(result(true), k -> " "));
        assertFalse(GithubStepSummary.write(null, k -> dir.resolve("s.md").toString()));
        assertFalse(GithubStepSummary.write(result(true), k -> dir.toString()), "a path that is a folder");
        assertFalse(GithubStepSummary.write(result(true), k -> "bad\u0000name"));
    }

    @Test
    void recognizesAReadOnlyToken() {
        assertTrue(GithubStepSummary.readOnlyToken(
                new IOException("GitHub issue comment create returned HTTP 403: Resource not accessible by integration")));
        assertFalse(GithubStepSummary.readOnlyToken(new IOException("GitHub issue comment create returned HTTP 403: forbidden")),
                "a generic 403 can be a real permissions error");
        assertFalse(GithubStepSummary.readOnlyToken(new IOException("GitHub issue comment create returned HTTP 500: x")));
        assertFalse(GithubStepSummary.readOnlyToken(new IOException((String) null)));
        assertFalse(GithubStepSummary.readOnlyToken(new IllegalStateException("HTTP 403")));
    }

    @Test
    void checkConclusionIsNeutralForAnIncompleteRun() {
        assertEquals("success", GithubChecksPublisher.conclusion(result(true)));
        assertEquals("failure", GithubChecksPublisher.conclusion(result(false)));
        assertEquals("neutral", GithubChecksPublisher.conclusion(
                result(true, "[RUN-BUDGET] run budget of 5s reached; not checked by: duplication.")));
        assertEquals("failure", GithubChecksPublisher.conclusion(
                result(false, "[RUN-BUDGET] run budget of 5s reached; not checked by: duplication.")),
                "a blocking finding found before the budget ended still fails");
        assertEquals("neutral", GithubChecksPublisher.conclusion(
                new AIVResult(false, List.of(), List.of(GithubSkipLabel.NOTICE_PREFIX + " skipped by label"))));
    }
}
