/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.model;

import io.github.vaquarkhan.aiv.util.JsonLite;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One shape-first review decision derived from deterministic facts. It routes work; it never decides merge value.
 * The notice representation keeps the decision attached when callers add notices to an {@link AIVResult}.
 */
public final class ReviewDisposition {

    public static final String NOTICE_PREFIX = "[REVIEW-DISPOSITION] ";
    public static final String RETURN_TO_AUTHOR = "RETURN_TO_AUTHOR";
    public static final String WAITING_ON_CI = "WAITING_ON_CI";
    public static final String TRIAGE_POLICY = "TRIAGE_POLICY";
    public static final String DEEP_REVIEW = "DEEP_REVIEW";
    public static final String NORMAL_REVIEW = "NORMAL_REVIEW";

    private static final List<String> VISIBLE_ADVISORY_PREFIXES = List.of(
            "invariant.placeholder", "invariant.placeholder-test",
            "security.assigned-secret", "security.high-entropy-secret",
            "test-adequacy.assertion-free-test", "test-adequacy.weakened-test",
            "dependency.unresolved-", "package-existence.unknown");

    private final String shape;
    private final String disposition;
    private final List<String> reasons;
    private final String nextStep;
    private final int hiddenFindingCount;
    /** Keys of advisory findings an adjudicator rated likely noise; they are counted as hidden. */
    private final List<String> adjudicatedNoise;

    public ReviewDisposition(String shape, String disposition, List<String> reasons,
                             String nextStep, int hiddenFindingCount) {
        this(shape, disposition, reasons, nextStep, hiddenFindingCount, List.of());
    }

    public ReviewDisposition(String shape, String disposition, List<String> reasons,
                             String nextStep, int hiddenFindingCount, List<String> adjudicatedNoise) {
        this.adjudicatedNoise = adjudicatedNoise == null ? List.of() : List.copyOf(adjudicatedNoise);
        if (shape == null || shape.isBlank() || disposition == null || disposition.isBlank()) {
            throw new IllegalArgumentException("review shape and disposition are required");
        }
        if (hiddenFindingCount < 0) {
            throw new IllegalArgumentException("hidden finding count cannot be negative");
        }
        this.shape = shape;
        this.disposition = disposition;
        this.reasons = reasons == null ? List.of() : List.copyOf(reasons);
        this.nextStep = nextStep == null ? "" : nextStep;
        this.hiddenFindingCount = hiddenFindingCount;
    }

    public String shape() { return shape; }
    public String disposition() { return disposition; }
    public List<String> reasons() { return reasons; }
    public String nextStep() { return nextStep; }
    public int hiddenFindingCount() { return hiddenFindingCount; }

    /** Hard findings always remain visible; special PR shapes hide advisory detail behind the JSON report. */
    public boolean showFinding(boolean blocksCi, String ruleId) {
        if (blocksCi) {
            return true;
        }
        if (RETURN_TO_AUTHOR.equals(disposition) || WAITING_ON_CI.equals(disposition)
                || TRIAGE_POLICY.equals(disposition)) {
            return false;
        }
        String rule = ruleId == null ? "" : ruleId;
        return VISIBLE_ADVISORY_PREFIXES.stream().anyMatch(rule::startsWith);
    }

    public List<String> adjudicatedNoise() { return adjudicatedNoise; }

    /** Stable identity of a finding inside one run: rule, file and line. */
    public static String key(Finding finding) {
        return finding.getRuleId() + "|" + finding.getFilePath() + "|" + finding.getStartLine();
    }

    /**
     * As {@link #showFinding(boolean, String)}, and an advisory finding an adjudicator rated likely noise is
     * hidden. A blocking finding is shown whatever any adjudicator said.
     */
    public boolean showFinding(boolean blocksCi, Finding finding) {
        return showFinding(blocksCi, finding.getRuleId()) && (blocksCi || !adjudicatedNoise.contains(key(finding)));
    }

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("shape", shape);
        out.put("disposition", disposition);
        out.put("reasons", reasons);
        out.put("next_step", nextStep);
        out.put("hidden_finding_count", hiddenFindingCount);
        if (!adjudicatedNoise.isEmpty()) {
            out.put("adjudicated_noise", adjudicatedNoise);
        }
        return out;
    }

    public String toNotice() {
        return NOTICE_PREFIX + JsonLite.write(toMap());
    }

    /** Last valid disposition notice wins, matching other append-only run notices. */
    public static Optional<ReviewDisposition> fromNotices(List<String> notices) {
        ReviewDisposition found = null;
        if (notices == null) {
            return Optional.empty();
        }
        for (String notice : notices) {
            if (notice == null || !notice.startsWith(NOTICE_PREFIX)) {
                continue;
            }
            try {
                Object parsed = JsonLite.parse(notice.substring(NOTICE_PREFIX.length()));
                String shape = JsonLite.str(JsonLite.get(parsed, "shape"));
                String disposition = JsonLite.str(JsonLite.get(parsed, "disposition"));
                String next = JsonLite.str(JsonLite.get(parsed, "next_step"));
                Object hidden = JsonLite.get(parsed, "hidden_finding_count");
                List<String> reasons = new ArrayList<>();
                for (Object value : JsonLite.list(JsonLite.get(parsed, "reasons"))) {
                    reasons.add(String.valueOf(value));
                }
                List<String> noise = new ArrayList<>();
                for (Object value : JsonLite.list(JsonLite.get(parsed, "adjudicated_noise"))) {
                    noise.add(String.valueOf(value));
                }
                if (shape != null && disposition != null && hidden instanceof Number n) {
                    found = new ReviewDisposition(shape, disposition, reasons, next, n.intValue(), noise);
                }
            } catch (IllegalArgumentException ignored) {
                // A malformed untrusted notice cannot alter publication.
            }
        }
        return Optional.ofNullable(found);
    }
}
