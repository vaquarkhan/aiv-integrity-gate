/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.design;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;
import io.github.vaquarkhan.aiv.util.FileExtensions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Design compliance gate using YAML rules. Checks forbidden/required patterns.
 * For {@code .java} sources, comments and string literals are stripped before token-aware checks.
 * When the diff carries a unified patch, forbidden calls are reported only on added lines, so
 * pre-existing code in a touched file does not fail the change. Required calls are checked on the
 * whole file.
 *
 * @author Vaquar Khan
 */
public final class DesignComplianceGate implements QualityGate {

    private static final String RULES_PATH_KEY = "rules_path";

    @Override
    public String getId() {
        return "design";
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Map<String, Object> gateConfig = getGateConfig(context);
        String rulesPath = getConfigString(context, RULES_PATH_KEY, ".aiv/design-rules.yaml");
        java.nio.file.Path resolvedRules = context.getPolicyWorkspace().resolve(rulesPath);
        if (gateConfig.containsKey(RULES_PATH_KEY) && !".aiv/design-rules.yaml".equals(rulesPath)
                && !java.nio.file.Files.isRegularFile(resolvedRules)) {
            throw new IllegalArgumentException("Configured design rules file not found: " + rulesPath);
        }
        Set<String> extensions = FileExtensions.fromConfig(gateConfig);
        DesignRules rules = DesignRulesLoader.load(resolvedRules);

        if (rules == null || rules.getConstraints().isEmpty()) {
            return GateResult.pass(getId());
        }

        String rawDiff = context.getDiff().getRawDiff();
        boolean scoped = rawDiff != null && !rawDiff.isBlank();
        Map<String, List<AddedDiffLines.Line>> added = AddedDiffLines.parse(rawDiff);
        List<String> violations = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            if (!FileExtensions.matches(file.getPath(), extensions)) {
                continue;
            }
            String content = file.getContent();
            String path = file.getPath();
            List<AddedDiffLines.Line> addedLines = added.getOrDefault(AddedDiffLines.norm(path), List.of());
            String pathLower = path.toLowerCase();
            String ruleSurface = JavaDesignSurface.lowerForRuleMatching(path, content);
            String rawSurface = content == null ? "" : content.toLowerCase();
            for (DesignRules.Constraint c : rules.getConstraints()) {
                // Attribution markers often live in comments/strings; do not strip those for this constraint.
                boolean attributionConstraint = c.getId() != null
                        && c.getId().toLowerCase().contains("ai-generated");
                String surface = attributionConstraint ? rawSurface : ruleSurface;
                boolean applies = c.getKeywords().isEmpty()
                        || c.getKeywords().stream().anyMatch(k ->
                        containsPattern(surface, k) || containsPattern(pathLower, k));
                if (!applies) {
                    continue;
                }
                for (String forbidden : c.getForbiddenCalls()) {
                    if (containsPattern(surface, forbidden)) {
                        int line = scoped
                                ? firstAddedLineMatching(path, addedLines, forbidden, attributionConstraint)
                                : lineOfCaseInsensitiveSubstring(content, forbidden);
                        if (line < 1) {
                            continue;
                        }
                        String msg = String.format("Forbidden call '%s' in %s (constraint: %s)", forbidden, path, c.getId());
                        violations.add(msg);
                        findings.add(Finding.atLine("design.forbidden." + c.getId(), path, line, msg));
                    }
                }
                for (String required : c.getRequiredCalls()) {
                    if (!containsPattern(surface, required)) {
                        String msg = String.format("Required call '%s' missing in %s (constraint: %s)", required, path, c.getId());
                        violations.add(msg);
                        findings.add(Finding.atLine("design.required." + c.getId(), path, 1, msg));
                    }
                }
            }
        }
        if (violations.isEmpty()) {
            return GateResult.pass(getId());
        }
        return GateResult.fail(getId(), String.join("\n", violations), findings);
    }

    static int firstAddedLineMatching(String path, List<AddedDiffLines.Line> addedLines, String forbidden,
                                      boolean rawText) {
        for (AddedDiffLines.Line line : addedLines) {
            String surface = rawText
                    ? line.text().toLowerCase()
                    : JavaDesignSurface.lowerForRuleMatching(path, line.text());
            if (containsPattern(surface, forbidden)) {
                return line.number();
            }
        }
        return -1;
    }

    private static int lineOfCaseInsensitiveSubstring(String content, String needle) {
        if (needle == null || needle.isEmpty()) {
            return 1;
        }
        String lower = content.toLowerCase();
        int idx = lower.indexOf(needle.toLowerCase());
        if (idx < 0) {
            return 1;
        }
        return content.substring(0, idx).split("\n", -1).length;
    }

    private static boolean containsPattern(String surface, String pattern) {
        if (surface == null || pattern == null || pattern.isBlank()) {
            return false;
        }
        String normalizedPattern = pattern.toLowerCase();
        if (!isTokenPattern(normalizedPattern)) {
            return phrasePattern(normalizedPattern).matcher(surface).find();
        }
        return tokenPattern(normalizedPattern).matcher(surface).find();
    }

    private static boolean isTokenPattern(String pattern) {
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '_'
                    || c == '$'
                    || c == '.';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private static Pattern tokenPattern(String pattern) {
        String[] parts = pattern.split("\\.");
        StringBuilder regex = new StringBuilder("(?<![a-z0-9_$])");
        for (int i = 0; i < parts.length; i++) {
            regex.append(Pattern.quote(parts[i]));
            if (i + 1 < parts.length) {
                regex.append("\\s*\\.\\s*");
            }
        }
        regex.append("(?![a-z0-9_$])");
        return Pattern.compile(regex.toString());
    }

    private static Pattern phrasePattern(String pattern) {
        String normalized = pattern.trim().replaceAll("\\s+", " ");
        StringBuilder regex = new StringBuilder("(?<![a-z0-9_$])");
        String[] parts = normalized.split(" ");
        for (int i = 0; i < parts.length; i++) {
            regex.append(Pattern.quote(parts[i]));
            if (i + 1 < parts.length) {
                regex.append("\\s+");
            }
        }
        if (parts.length == 1) {
            // Single token (e.g. "AI-generated"): allow trailing prose.
            regex.append("(?![a-z0-9_$])");
        } else {
            // Multi-word phrase: do not match a proper prefix of a longer phrase
            // ("Generated by AI" must not hit "generated by ai doctor notes").
            regex.append("(?!\\s+[a-z0-9_$])(?![a-z0-9_$])");
        }
        return Pattern.compile(regex.toString());
    }

    private Map<String, Object> getGateConfig(AIVContext context) {
        return context.getConfig().getGates().stream()
                .filter(g -> getId().equals(g.getId()))
                .findFirst()
                .map(AIVConfig.GateConfig::getConfig)
                .orElse(Map.of());
    }

    private String getConfigString(AIVContext context, String key, String defaultValue) {
        Object v = getGateConfig(context).get(key);
        return v != null ? v.toString() : defaultValue;
    }
}
