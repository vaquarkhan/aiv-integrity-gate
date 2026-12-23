/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.util.JsonLite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maps an AIV gate report onto one review-readiness label set. Local only; never writes to GitHub.
 * The labels rank what a human still needs. They do not decide whether a change is worth keeping.
 */
public final class TriageReadinessCommand {

    static final String SCHEMA = "aiv-readiness/1";
    private static final Set<String> INTENT = Set.of(
            "policy.template-compliance", "policy.small-intent-large-diff", "policy.small-fix-huge-diff",
            "policy.missing-verification-note", "pr-metadata");
    private static final Set<String> TESTS = Set.of(
            "test-adequacy.missing-tests", "test-adequacy.unreferenced-change", "test-adequacy.uncovered-change",
            "test-adequacy.weakened-test", "policy.untested-source-change");
    private static final Set<String> ISSUE = Set.of("policy.external-unlinked-source-change");

    private TriageReadinessCommand() {
    }

    public static int run(String[] args) {
        try {
            Path input = null;
            Path output = null;
            for (int i = 1; i < args.length; i++) {
                if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                    throw new IllegalArgumentException("Unknown triage readiness option or missing value: " + args[i]);
                }
                String value = args[++i];
                if ("--input".equals(args[i - 1])) {
                    if (input != null) {
                        throw new IllegalArgumentException("Duplicate --input");
                    }
                    input = Path.of(value);
                } else if ("--output-json".equals(args[i - 1])) {
                    if (output != null) {
                        throw new IllegalArgumentException("Duplicate --output-json");
                    }
                    output = Path.of(value);
                } else {
                    throw new IllegalArgumentException("Unknown triage readiness option: " + args[i - 1]);
                }
            }
            if (input == null || output == null) {
                throw new IllegalArgumentException("triage readiness needs --input and --output-json");
            }
            Map<String, Object> result = compose(JsonLite.parse(Files.readString(input, StandardCharsets.UTF_8)));
            Path parent = output.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(output, JsonLite.write(result) + "\n", StandardCharsets.UTF_8);
            System.out.println("AIV triage readiness: " + result.get("labels") + "; local only; side_effects=0");
            return 0;
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("AIV triage error: " + e.getMessage());
            return 2;
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> compose(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("readiness input must be an AIV JSON report object");
        }
        Object gatesRaw = map.get("gates");
        if (!(gatesRaw instanceof List<?> gates)) {
            throw new IllegalArgumentException("readiness input must contain a gates array");
        }
        LinkedHashSet<String> rules = new LinkedHashSet<>();
        boolean blocking = false;
        for (Object gate : gates) {
            if (!(gate instanceof Map<?, ?> g)) {
                throw new IllegalArgumentException("readiness gates entries must be objects");
            }
            if (Boolean.TRUE.equals(g.get("blocks_ci"))) {
                blocking = true;
            }
            Object findings = g.get("findings");
            if (!(findings instanceof List<?> list)) {
                continue;
            }
            for (Object finding : list) {
                if (finding instanceof Map<?, ?> f && f.get("rule_id") instanceof String id && !id.isBlank()) {
                    rules.add(id);
                }
            }
        }
        List<String> labels = new ArrayList<>();
        if (blocking) {
            labels.add("aiv:needs-fix");
        }
        if (matches(rules, INTENT) || rules.stream().anyMatch(r -> r.startsWith("pr-metadata"))) {
            labels.add("aiv:needs-intent");
        }
        if (matches(rules, TESTS)) {
            labels.add("aiv:needs-tests");
        }
        if (matches(rules, ISSUE)) {
            labels.add("aiv:needs-issue");
        }
        List<Object> notChecked = map.get("not_checked") instanceof List<?> nc ? new ArrayList<>(nc) : List.of();
        boolean fullyChecked = !Boolean.FALSE.equals(map.get("fully_checked")) && notChecked.isEmpty();
        if (labels.isEmpty()) {
            labels.add(fullyChecked ? "aiv:review-ready" : "aiv:review-ready-with-gaps");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema_version", SCHEMA);
        out.put("labels", labels);
        out.put("review_ready", labels.equals(List.of("aiv:review-ready")));
        out.put("fully_checked", fullyChecked);
        out.put("not_checked", notChecked);
        out.put("evidence_rules", List.copyOf(rules));
        out.put("blocking", blocking);
        out.put("side_effects", List.of());
        return out;
    }

    private static boolean matches(Set<String> rules, Set<String> wanted) {
        for (String rule : rules) {
            if (wanted.contains(rule)) {
                return true;
            }
        }
        return false;
    }
}
