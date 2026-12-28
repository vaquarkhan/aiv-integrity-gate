/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.ReviewDisposition;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Deterministic PR-shape and review-disposition classifier. It has no merge authority. */
final class ReviewShapeAnalyzer {
    private static final Pattern RELEASE = Pattern.compile("(?i)(?:^|\\b)(?:release|version)\\s+v?\\d");
    private static final Pattern BRANCH_MERGE = Pattern.compile("(?i)^merge\\s+.+\\s+(?:to|into)\\s+.+");
    private static final Pattern DEPENDENCY_SYNC = Pattern.compile(
            "(?i)^deps(?:\\([^)]*\\))?:\\s*(?:upgrade|update|bump)\\b");
    private static final Pattern SMALL_INTENT = Pattern.compile(
            "(?i)\\b(?:focused|small|single|only|limited to|one[- ]file|files changed)\\b");
    private static final List<String> ROUTING_RULES = List.of(
            "cohesion.", "tangled-change.", "duplication.", "deadcode.", "density.",
            "review-effort.", "build-smell.", "change-policy.");

    /** Router thresholds live in trusted base-ref config instead of code-only constants. */
    record Policy(int deepReviewFiles, int deepReviewLines, int contaminatedFiles, int focusedContaminatedFiles,
                  int minRoutingSignals, boolean sizeRouting) {
        static Policy from(AIVContext context) {
            Object raw = context.getConfig().getGlobalConfig().get("review_router");
            Map<?, ?> cfg = raw instanceof Map<?, ?> map ? map : Map.of();
            int deep = positive(cfg.get("deep_review_files"), 50, "deep_review_files");
            int deepLines = positive(cfg.get("deep_review_lines"), 150, "deep_review_lines");
            int contaminated = positive(cfg.get("contaminated_files"), 300, "contaminated_files");
            int focused = positive(cfg.get("focused_contaminated_files"), 100, "focused_contaminated_files");
            int signals = positive(cfg.get("min_routing_signals"), 2, "min_routing_signals");
            if (focused > contaminated) {
                throw new IllegalArgumentException("review_router.focused_contaminated_files must not exceed contaminated_files");
            }
            Object sizeRaw = cfg.get("size_routing");
            if (sizeRaw != null && !(sizeRaw instanceof Boolean)) {
                throw new IllegalArgumentException("review_router.size_routing must be true or false");
            }
            boolean size = sizeRaw == null || (Boolean) sizeRaw;
            return new Policy(deep, deepLines, contaminated, focused, signals, size);
        }

        private static int positive(Object raw, int fallback, String name) {
            if (raw != null && !(raw instanceof Number)) {
                throw new IllegalArgumentException("review_router." + name + " must be a number");
            }
            int value = raw instanceof Number number ? number.intValue() : fallback;
            if (value < 1) {
                throw new IllegalArgumentException("review_router." + name + " must be at least 1");
            }
            return value;
        }
    }

    private ReviewShapeAnalyzer() {}

    static ReviewDisposition analyze(AIVContext context, List<GateResult> results, Function<String, String> env) {
        return analyze(context, results, env, PrFacts.EMPTY);
    }

    static ReviewDisposition analyze(AIVContext context, List<GateResult> results, Function<String, String> env,
                                     PrFacts facts) {
        return analyze(context, results, env, facts, List.of(), new ArrayList<>());
    }

    /** Advisory findings sent to an adjudicator per run; the rest keep their deterministic visibility. */
    static final int MAX_ADJUDICATED = 20;

    /**
     * Keys of visible advisory findings that an enabled adjudicator rated likely noise. Blocking findings are
     * never passed to an adjudicator, and an adjudicator that fails or answers out of shape changes nothing.
     */
    private static List<String> adjudicatedNoise(AIVContext context, List<GateResult> results,
                                                 ReviewDisposition provisional, List<FindingAdjudicator> adjudicators,
                                                 List<String> notices, RunBudget budget) {
        List<Finding> visible = new ArrayList<>();
        for (GateResult gate : results) {
            if (gate.isPassed() || gate.blocksCi()) continue;
            for (Finding finding : gate.getFindings()) {
                if (visible.size() < MAX_ADJUDICATED && provisional.showFinding(false, finding.getRuleId())) {
                    visible.add(finding);
                }
            }
        }
        List<String> noise = new ArrayList<>();
        if (visible.isEmpty()) return noise;
        for (FindingAdjudicator adjudicator : adjudicators) {
            if (!adjudicator.enabled(context)) continue;
            FindingAdjudicator.Verdicts verdicts;
            try {
                verdicts = budget == null
                        ? adjudicator.adjudicate(context, List.copyOf(visible))
                        : budget.adjudicate(adjudicator, context, List.copyOf(visible));
            } catch (RunBudget.AdjudicationStopped stopped) {
                notices.add("[ADJUDICATION] skipped: " + stopped.getMessage());
                continue;
            } catch (RuntimeException failed) {
                notices.add("[ADJUDICATION] ignored: adjudicator failed (" + failed.getClass().getSimpleName() + ")");
                continue;
            }
            if (verdicts == null || verdicts.labels() == null || verdicts.labels().size() != visible.size()) {
                notices.add("[ADJUDICATION] ignored: answer does not match the findings sent");
                continue;
            }
            int hidden = 0;
            for (int i = 0; i < visible.size(); i++) {
                String key = ReviewDisposition.key(visible.get(i));
                if (verdicts.labels().get(i) == FindingAdjudicator.Label.LIKELY_NOISE && !noise.contains(key)) {
                    noise.add(key);
                    hidden++;
                }
            }
            notices.add("[ADJUDICATION] " + visible.size() + " advisory findings rated, " + hidden
                    + " moved to hidden as likely noise; blocking findings are never rated. " + verdicts.summary());
        }
        return noise;
    }

    static ReviewDisposition analyze(AIVContext context, List<GateResult> results, Function<String, String> env,
                                     PrFacts facts, List<FindingAdjudicator> adjudicators, List<String> notices) {
        return analyze(context, results, env, facts, adjudicators, notices, null);
    }

    static ReviewDisposition analyze(AIVContext context, List<GateResult> results, Function<String, String> env,
                                     PrFacts facts, List<FindingAdjudicator> adjudicators, List<String> notices,
                                     RunBudget budget) {
        Function<String, String> lookup = env == null ? key -> null : env;
        String title = text(lookup.apply("AIV_PR_TITLE"));
        String body = text(lookup.apply("AIV_PR_BODY"));
        String labels = text(lookup.apply("AIV_PR_LABELS"));
        String signals = (title + " " + labels).toLowerCase(Locale.ROOT);
        int files = context.getDiff().getChangedFiles().size();
        int changedLines = Math.max(0, context.getDiff().getLinesAdded())
                + Math.max(0, context.getDiff().getLinesDeleted());
        Policy policy = Policy.from(context);

        String shape;
        if (signals.contains("rollup")) {
            shape = "rollup";
        } else if (signals.contains("subtree") || signals.contains("vendor sync") || signals.contains("vendor-sync")
                || DEPENDENCY_SYNC.matcher(title).find()) {
            shape = "subtree-vendor-sync";
        } else if (signals.contains("cherry-pick") || signals.contains("cherrypick") || signals.contains("backport")) {
            shape = "cherry-pick-backport";
        } else if (BRANCH_MERGE.matcher(title).find()) {
            shape = "branch-merge";
        } else if (RELEASE.matcher(title).find()) {
            shape = "aggregate-release";
        } else if (policy.sizeRouting() && (files >= policy.contaminatedFiles()
                || files >= policy.focusedContaminatedFiles() && SMALL_INTENT.matcher(title + " " + body).find())) {
            shape = "contaminated-branch";
        } else {
            shape = "normal-change";
        }

        List<String> hardRules = rules(results, true);
        List<String> routingRules = routingRules(results);
        boolean duplicate = truthy(lookup.apply("AIV_PR_DUPLICATE")) || labels.toLowerCase(Locale.ROOT).contains("duplicate")
                || !facts.duplicates().isEmpty();
        boolean queueLimit = truthy(lookup.apply("AIV_PR_OPEN_PRS_OVER_LIMIT")) || facts.overQueueLimit();
        String disposition;
        List<String> reasons = new ArrayList<>();
        String next;
        if (!hardRules.isEmpty()) {
            disposition = ReviewDisposition.RETURN_TO_AUTHOR;
            hardRules.stream().limit(3).forEach(r -> reasons.add("blocking finding: " + r));
            next = "Fix the blocking findings and push again.";
        } else if (duplicate || queueLimit) {
            disposition = ReviewDisposition.TRIAGE_POLICY;
            if (!facts.duplicates().isEmpty()) {
                facts.duplicates().forEach(d -> reasons.add(d.describe()));
            } else if (duplicate) {
                reasons.add("linked work appears to have another active pull request");
            }
            if (queueLimit) {
                reasons.add("contributor is over the repository open-PR limit");
            }
            next = "A maintainer should confirm the queue-policy proposal.";
        } else if (shape.equals("contaminated-branch")) {
            disposition = ReviewDisposition.RETURN_TO_AUTHOR;
            reasons.add(files + " changed files for a focused or unusually broad diff");
            reasons.add("routing policy: contaminated at " + policy.focusedContaminatedFiles()
                    + " focused / " + policy.contaminatedFiles() + " broad files");
            next = "Create a clean branch from the target base and cherry-pick the intended commits.";
        } else if (!shape.equals("normal-change")) {
            disposition = ReviewDisposition.WAITING_ON_CI;
            reasons.add("pull request shape: " + shape);
            next = "Run the shape-specific hard checks and CI; review component changes at their source.";
        } else if ((policy.sizeRouting() && (files > policy.deepReviewFiles()
                || changedLines > policy.deepReviewLines()))
                || routingRules.size() >= policy.minRoutingSignals()) {
            disposition = ReviewDisposition.DEEP_REVIEW;
            if (policy.sizeRouting() && files > policy.deepReviewFiles()) {
                reasons.add(files + " changed files");
                reasons.add("routing policy: deep review above " + policy.deepReviewFiles() + " files");
            }
            if (policy.sizeRouting() && changedLines > policy.deepReviewLines()) {
                reasons.add(changedLines + " changed lines");
                reasons.add("routing policy: deep review above " + policy.deepReviewLines() + " lines");
            }
            routingRules.stream().limit(3).forEach(r -> reasons.add("routing signal: " + r));
            next = "Assign focused human review; optional JEV may filter advisory evidence.";
        } else {
            disposition = ReviewDisposition.NORMAL_REVIEW;
            reasons.add(files + " changed file" + (files == 1 ? "" : "s"));
            next = "Proceed with normal human review.";
        }

        List<String> noise = adjudicatedNoise(context, results,
                new ReviewDisposition(shape, disposition, reasons, next, 0), adjudicators, notices, budget);
        ReviewDisposition provisional = new ReviewDisposition(shape, disposition, reasons, next, 0, noise);
        int hidden = 0;
        for (GateResult gate : results) {
            if (gate.isPassed()) continue;
            for (Finding finding : gate.getFindings()) {
                if (!provisional.showFinding(gate.blocksCi(), finding)) hidden++;
            }
        }
        return new ReviewDisposition(shape, disposition, reasons, next, hidden, noise);
    }

    private static List<String> rules(List<GateResult> results, boolean blocking) {
        List<String> out = new ArrayList<>();
        for (GateResult gate : results) {
            if (gate.isPassed() || gate.blocksCi() != blocking) continue;
            for (Finding finding : gate.getFindings()) {
                if (!out.contains(finding.getRuleId())) out.add(finding.getRuleId());
            }
        }
        return out;
    }

    private static List<String> routingRules(List<GateResult> results) {
        List<String> out = new ArrayList<>();
        for (String rule : rules(results, false)) {
            if (ROUTING_RULES.stream().anyMatch(rule::startsWith)) out.add(rule);
        }
        return out;
    }

    private static String text(String value) { return value == null ? "" : value.trim(); }
    private static boolean truthy(String value) {
        return value != null && (value.equalsIgnoreCase("true") || value.equals("1") || value.equalsIgnoreCase("yes"));
    }
}
