/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.NotChecked;

import java.nio.file.FileSystems;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.PatternSyntaxException;

/**
 * Global {@code coverage_policy}: with {@code require_fully_checked: true}, every file a gate left unverified and
 * every check a gate skipped must be approved by an {@code allow_not_checked} entry, or the run fails with a
 * blocking {@code coverage-policy} result. Off by default, so a pass with {@code fully_checked: false} stays a pass
 * unless the policy owner asks otherwise.
 *
 * <pre>
 * coverage_policy:
 *   require_fully_checked: true
 *   allow_not_checked:
 *     - rule: syntax.unverified       # rule id from not_checked: &lt;gate&gt;.unverified or &lt;gate&gt;.skipped
 *       paths: ["ui/**&#47;*.tsx"]       # optional globs; omitted matches every file and file-less checks
 *       reason: "checked by the project tsc job"
 * </pre>
 *
 * @author Vaquar Khan
 */
public record CoveragePolicy(boolean requireFullyChecked, List<Allowance> allowances) {

    public static final String GATE_ID = "coverage-policy";
    static final String RULE_ID = "coverage-policy.not-checked";
    static final String NOTICE_PREFIX = "[COVERAGE-ALLOWED]";
    static final CoveragePolicy OFF = new CoveragePolicy(false, List.of());
    private static final Set<String> KEYS = Set.of("require_fully_checked", "allow_not_checked");
    private static final Set<String> ALLOW_KEYS = Set.of("rule", "paths", "reason");

    /** One approved gap. Empty {@code paths} matches every item with the rule, with or without a file. */
    public record Allowance(String rule, List<String> paths, String reason) {
        boolean matches(NotChecked.Item item) {
            if (!rule.equals(item.ruleId())) {
                return false;
            }
            return paths.isEmpty() || item.file() != null && matchesAny(item.file(), paths);
        }
    }

    /** Outcome of {@link #evaluate}: the {@code coverage-policy} gate result and one notice per approved gap. */
    public record Outcome(GateResult gate, List<String> notices) {
    }

    /**
     * Parses the {@code coverage_policy} value of the global config; null means off.
     *
     * @throws IllegalArgumentException on an unknown key, a wrong type or an entry without rule or reason
     */
    public static CoveragePolicy parse(Object raw) {
        if (raw == null) {
            return OFF;
        }
        Map<?, ?> map = map(raw, "coverage_policy");
        unknownKeys(map, KEYS, "coverage_policy");
        Object require = map.get("require_fully_checked");
        if (require != null && !(require instanceof Boolean)) {
            throw new IllegalArgumentException("coverage_policy.require_fully_checked must be true or false");
        }
        Object allowRaw = map.get("allow_not_checked");
        if (allowRaw != null && !(allowRaw instanceof List<?>)) {
            throw new IllegalArgumentException("coverage_policy.allow_not_checked must be a list");
        }
        List<Allowance> allowances = new ArrayList<>();
        List<?> entries = allowRaw == null ? List.of() : (List<?>) allowRaw;
        for (int i = 0; i < entries.size(); i++) {
            String where = "coverage_policy.allow_not_checked[" + i + "]";
            Map<?, ?> entry = map(entries.get(i), where);
            unknownKeys(entry, ALLOW_KEYS, where);
            allowances.add(new Allowance(text(entry.get("rule"), where + ".rule"), globs(entry.get("paths"), where),
                    text(entry.get("reason"), where + ".reason")));
        }
        return new CoveragePolicy(Boolean.TRUE.equals(require), List.copyOf(allowances));
    }

    /** Checks the gaps of {@code result} against the allowances. Call only when {@link #requireFullyChecked()}. */
    public Outcome evaluate(AIVResult result) {
        List<Finding> unapproved = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        for (NotChecked.Item item : NotChecked.of(result)) {
            Allowance allowed = allowances.stream().filter(a -> a.matches(item)).findFirst().orElse(null);
            if (allowed != null) {
                notices.add(NOTICE_PREFIX + " " + NotChecked.describe(item) + " (approved: " + allowed.reason() + ")");
            } else {
                unapproved.add(Finding.atLine(RULE_ID, item.file() == null ? "(run)" : item.file(), 1,
                        item.ruleId() + " not approved by coverage_policy.allow_not_checked: "
                                + NotChecked.describe(item)));
            }
        }
        GateResult gate = unapproved.isEmpty()
                ? GateResult.pass(GATE_ID)
                : GateResult.fail(GATE_ID, unapproved.size() + " not-checked item(s) not approved by"
                        + " coverage_policy.allow_not_checked; require_fully_checked is true", unapproved);
        return new Outcome(gate, List.copyOf(notices));
    }

    /**
     * Strict glob match on the repository-relative path. {@code dir/**&#47;*.ext} also matches files directly in
     * {@code dir}, as in most CI tools; there is no substring fallback, so an approval never widens by accident.
     */
    static boolean matchesAny(String file, List<String> globs) {
        java.nio.file.Path path = Paths.get(file.replace('\\', '/'));
        for (String glob : globs) {
            for (PathMatcher m : matchers(glob)) {
                if (m.matches(path)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<PathMatcher> matchers(String glob) {
        List<PathMatcher> out = new ArrayList<>();
        out.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
        if (glob.contains("/**/")) {
            out.add(FileSystems.getDefault().getPathMatcher("glob:" + glob.replace("/**/", "/")));
        }
        return out;
    }

    private static Map<?, ?> map(Object raw, String where) {
        if (!(raw instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException(where + " must be a mapping");
        }
        return m;
    }

    private static void unknownKeys(Map<?, ?> map, Set<String> allowed, String where) {
        for (Object key : map.keySet()) {
            if (!allowed.contains(String.valueOf(key))) {
                throw new IllegalArgumentException(where + ": unknown key '" + key + "'");
            }
        }
    }

    private static String text(Object raw, String where) {
        if (!(raw instanceof String s) || s.isBlank()) {
            throw new IllegalArgumentException(where + " is required");
        }
        return s.trim();
    }

    private static List<String> globs(Object raw, String where) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list) || list.isEmpty()
                || list.stream().anyMatch(p -> !(p instanceof String s) || s.isBlank())) {
            throw new IllegalArgumentException(where + ".paths must be a non-empty list of globs");
        }
        List<String> globs = list.stream().map(p -> ((String) p).trim()).toList();
        for (String glob : globs) {
            try {
                matchers(glob);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException(where + ".paths: invalid glob '" + glob + "'");
            }
        }
        return globs;
    }
}
