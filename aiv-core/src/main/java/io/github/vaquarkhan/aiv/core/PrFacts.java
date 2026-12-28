/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.util.JsonLite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Facts about the pull-request queue that AIV cannot compute from a diff: likely duplicates and the author's
 * open-PR count. They are produced outside AIV (a duplicate detector such as Jinx, a triage snapshot) and read
 * from one JSON file. AIV does not call the network for them and never blocks on them: they only route.
 *
 * <p>Two shapes are accepted. AIV's own:
 * <pre>
 * {"duplicate_of": [{"number": 50702, "score": 0.91, "source": "jinx", "same_author": false,
 *                    "reasons": ["shares 4 of 5 changed files"]}],
 *  "author_open_prs": 14, "author_open_pr_limit": 10}
 * </pre>
 * and the output of {@code jinx check --json} / {@code jinx precheck --json}
 * ({@code {"pr", "threshold", "matches": [{"number", "score", "reasons", "flag"}]}}), where only matches the
 * detector itself flagged are used.
 *
 * <p>A missing, oversized or malformed file yields {@link #EMPTY} plus a warning; it cannot fail the run.
 */
final class PrFacts {

    /** A candidate below this score is not reported; it is the default warning threshold of the detector. */
    static final double MIN_SCORE = 0.5;
    static final long MAX_BYTES = 1_000_000L;
    static final int MAX_DUPLICATES = 3;
    static final PrFacts EMPTY = new PrFacts(List.of(), false, null, null, null, null, null);

    record Duplicate(int number, double score, String source, List<String> reasons) {
        String describe() {
            StringBuilder out = new StringBuilder("possible duplicate of #").append(number);
            if (!source.isEmpty() || score >= 0) {
                out.append(" (");
                if (!source.isEmpty()) {
                    out.append(source);
                }
                if (score >= 0) {
                    out.append(source.isEmpty() ? "" : ", ").append("score ")
                            .append(String.format(java.util.Locale.ROOT, "%.2f", score));
                }
                out.append(')');
            }
            if (!reasons.isEmpty()) {
                out.append(": ").append(reasons.get(0));
            }
            return out.toString();
        }
    }

    private final List<Duplicate> duplicates;
    private final boolean overQueueLimit;
    private final String warning;
    private final String repository;
    private final Integer pullRequest;
    private final String headSha;
    private final Instant generatedAt;

    private PrFacts(List<Duplicate> duplicates, boolean overQueueLimit, String warning,
                    String repository, Integer pullRequest, String headSha, Instant generatedAt) {
        this.duplicates = List.copyOf(duplicates);
        this.overQueueLimit = overQueueLimit;
        this.warning = warning;
        this.repository = repository;
        this.pullRequest = pullRequest;
        this.headSha = headSha;
        this.generatedAt = generatedAt;
    }

    List<Duplicate> duplicates() { return duplicates; }
    boolean overQueueLimit() { return overQueueLimit; }
    /** Why the file was ignored, or null. */
    String warning() { return warning; }

    /** Reads {@code file}; a relative path resolves against {@code workspace}. Null or blank means no facts. */
    static PrFacts load(Path workspace, String file) {
        if (file == null || file.isBlank()) {
            return EMPTY;
        }
        try {
            Path path = Path.of(file.trim());
            if (!path.isAbsolute() && workspace != null) {
                path = workspace.resolve(path).normalize();
            }
            if (!Files.isRegularFile(path)) {
                return ignored("file not found");
            }
            if (Files.size(path) > MAX_BYTES) {
                return ignored("file is larger than " + MAX_BYTES + " bytes");
            }
            return parse(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return ignored(e.getClass().getSimpleName());
        }
    }

    static PrFacts parse(String json) {
        Object root;
        try {
            root = JsonLite.parse(json);
        } catch (IllegalArgumentException e) {
            return ignored("not valid JSON");
        }
        if (!(root instanceof java.util.Map<?, ?>)) {
            return ignored("top level is not a JSON object");
        }
        List<Duplicate> out = new ArrayList<>();
        Object own = JsonLite.get(root, "duplicate_of");
        Object jinx = JsonLite.get(root, "matches");
        boolean fromJinx = own == null && jinx != null;
        for (Object item : JsonLite.list(fromJinx ? jinx : own)) {
            if (!(JsonLite.get(item, "number") instanceof Number number) || number.intValue() <= 0) {
                continue;
            }
            if (Boolean.TRUE.equals(JsonLite.get(item, "same_author"))) {
                continue; // stacked, follow-up and backport PRs by the same author are not duplicates
            }
            if (fromJinx && !Boolean.TRUE.equals(JsonLite.get(item, "flag"))) {
                continue;
            }
            double score = JsonLite.get(item, "score") instanceof Number s ? s.doubleValue() : -1;
            if (score >= 0 && score < MIN_SCORE) {
                continue;
            }
            String source = JsonLite.str(JsonLite.get(item, "source"));
            List<String> reasons = new ArrayList<>();
            for (Object reason : JsonLite.list(JsonLite.get(item, "reasons"))) {
                reasons.add(oneLine(String.valueOf(reason)));
            }
            out.add(new Duplicate(number.intValue(), score,
                    source == null ? (fromJinx ? "jinx" : "") : oneLine(source), reasons));
            if (out.size() == MAX_DUPLICATES) {
                break;
            }
        }
        boolean over = JsonLite.get(root, "author_open_prs") instanceof Number open
                && JsonLite.get(root, "author_open_pr_limit") instanceof Number limit
                && limit.intValue() > 0 && open.intValue() > limit.intValue();
        String repository = first(JsonLite.str(JsonLite.get(root, "repository")), JsonLite.str(JsonLite.get(root, "repo")));
        Integer pullRequest = JsonLite.get(root, "pull_request") instanceof Number pr ? pr.intValue()
                : JsonLite.get(root, "pr") instanceof Number pr ? pr.intValue() : null;
        String headSha = JsonLite.str(JsonLite.get(root, "head_sha"));
        Instant generatedAt = null;
        String generated = JsonLite.str(JsonLite.get(root, "generated_at"));
        if (generated != null) {
            try {
                generatedAt = Instant.parse(generated);
            } catch (DateTimeParseException invalidTime) {
                return ignored("generated_at is not an ISO-8601 instant");
            }
        }
        return new PrFacts(out, over, null, repository, pullRequest, headSha, generatedAt);
    }

    /**
     * Binds facts to the run when the producer supplied identity and time fields. A mismatched or stale file is
     * ignored. Legacy/Jinx output without all fields still routes because it has no merge authority, but carries
     * a visible warning so maintainers know that freshness was not verified.
     */
    PrFacts validateBinding(String expectedRepository, Integer expectedPullRequest, String expectedHeadSha,
                            Instant now, long maxAgeMinutes) {
        if (this == EMPTY || warning != null) return this;
        if (repository != null && expectedRepository != null && !repository.equalsIgnoreCase(expectedRepository)) {
            return ignored("repository binding does not match this run");
        }
        if (pullRequest != null && expectedPullRequest != null && !pullRequest.equals(expectedPullRequest)) {
            return ignored("pull_request binding does not match this run");
        }
        if (headSha != null && expectedHeadSha != null && !sameObject(headSha, expectedHeadSha)) {
            return ignored("head_sha binding does not match this run");
        }
        if (generatedAt != null) {
            if (generatedAt.isAfter(now.plus(Duration.ofMinutes(5)))) {
                return ignored("generated_at is in the future");
            }
            if (maxAgeMinutes > 0 && generatedAt.isBefore(now.minus(Duration.ofMinutes(maxAgeMinutes)))) {
                return ignored("facts are older than " + maxAgeMinutes + " minutes");
            }
        }
        boolean unbound = expectedRepository == null || expectedPullRequest == null || expectedHeadSha == null
                || repository == null || pullRequest == null || headSha == null || generatedAt == null;
        return unbound ? new PrFacts(duplicates, overQueueLimit,
                "[PR-FACTS] accepted legacy/unbound facts; repository, pull_request, head_sha and generated_at"
                        + " were not all available, so freshness was not fully verified",
                repository, pullRequest, headSha, generatedAt) : this;
    }

    boolean matchesHead(String expected) {
        return headSha != null && sameObject(headSha, expected);
    }

    private static boolean sameObject(String left, String right) {
        String a = left.trim().toLowerCase(java.util.Locale.ROOT);
        String b = right.trim().toLowerCase(java.util.Locale.ROOT);
        return a.equals(b) || a.length() >= 7 && b.startsWith(a) || b.length() >= 7 && a.startsWith(b);
    }

    private static String first(String a, String b) {
        return a == null || a.isBlank() ? b : a;
    }

    /** Fact text is untrusted: keep it on one short line so it cannot reshape the ticket. */
    static String oneLine(String text) {
        String flat = text.replaceAll("[\\r\\n\\t`|<>]+", " ").trim();
        return flat.length() > 120 ? flat.substring(0, 120) + "..." : flat;
    }

    private static PrFacts ignored(String why) {
        return new PrFacts(List.of(), false, "[PR-FACTS] ignored: " + why,
                null, null, null, null);
    }
}
