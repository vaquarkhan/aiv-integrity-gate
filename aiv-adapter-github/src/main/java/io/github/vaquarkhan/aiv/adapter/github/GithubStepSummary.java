/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.NotChecked;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.function.Function;

/**
 * Writes the review ticket to the GitHub Actions job summary ({@code GITHUB_STEP_SUMMARY}).
 *
 * <p>The job summary needs no token. A pull request from a fork runs with a read-only token, so AIV cannot
 * comment or label there; the summary is where its ticket is still readable.
 */
public final class GithubStepSummary {

    private GithubStepSummary() {
    }

    /**
     * Appends the ticket when {@code GITHUB_STEP_SUMMARY} is set. A summary that cannot be written is not an
     * error: the verdict and the reports do not depend on it.
     *
     * @return true when the summary was written
     */
    public static boolean write(AIVResult result, Function<String, String> env) {
        String file = env.apply("GITHUB_STEP_SUMMARY");
        if (result == null || file == null || file.isBlank()) {
            return false;
        }
        String ticket = GithubPrDeterministicFindingsPublisher.render(
                GithubPrDeterministicFindingsPublisher.select(result, List.of(), List.of()),
                result.getNotices(), NotChecked.of(result));
        try {
            Files.writeString(Path.of(file.trim()), ticket + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return true;
        } catch (IOException | RuntimeException cannotWrite) {
            return false;
        }
    }

    /**
     * True when a GitHub publication failed only because the token may not write: HTTP 403 "Resource not
     * accessible by integration", which is what a fork pull request gets. Such a failure must not fail the job.
     */
    public static boolean readOnlyToken(Exception failure) {
        String message = failure.getMessage();
        String lower = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
        return failure instanceof IOException && message != null && message.contains("HTTP 403")
                && lower.contains("resource not accessible by integration");
    }
}
