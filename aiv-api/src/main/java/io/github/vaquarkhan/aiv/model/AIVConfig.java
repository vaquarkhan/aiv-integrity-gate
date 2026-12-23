/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.model;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Configuration for AIV gates. Loaded from .aiv/config.yaml.
 *
 * @author Vaquar Khan
 */
public final class AIVConfig {

    private final List<GateConfig> gates;
    private final Map<String, Object> globalConfig;

    public AIVConfig(List<GateConfig> gates, Map<String, Object> globalConfig) {
        this.gates = gates == null ? Collections.emptyList() : List.copyOf(gates);
        this.globalConfig = globalConfig == null ? Collections.emptyMap() : Map.copyOf(globalConfig);
    }

    public List<GateConfig> getGates() {
        return gates;
    }

    public Map<String, Object> getGlobalConfig() {
        return globalConfig;
    }

    public Optional<GateConfig> findGate(String id) {
        return gates.stream().filter(g -> g.getId().equals(id)).findFirst();
    }

    /** Resolve a rule-specific action from a gate's config. Exact IDs win over family wildcards. */
    public String getRuleAction(String gateId, String ruleId, String defaultAction) {
        return findGate(gateId)
                .map(g -> g.resolveRuleAction(ruleId, defaultAction))
                .orElse(defaultAction);
    }

    /** True when pinned gate policy forbids baseline and inline suppression for this rule. */
    public boolean isRuleUnsuppressible(String gateId, String ruleId) {
        return findGate(gateId).map(g -> g.isRuleUnsuppressible(ruleId)).orElse(false);
    }

    /**
     * Returns path patterns to exclude from validation (e.g. generated dirs, *.pb.java).
     */
    @SuppressWarnings("unchecked")
    public List<String> getExcludePaths() {
        Object val = globalConfig.get("exclude_paths");
        if (val instanceof List) {
            return ((List<?>) val).stream()
                    .filter(o -> o != null)
                    .map(Object::toString)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    /**
     * Returns any {@code skip_allowlist} entries from the global configuration.
     *
     * <p>This setting is retained for configuration compatibility only and has no effect:
     * {@code /aiv skip} is never honored, every attempt emits {@code [SKIP-IGNORED]},
     * and the orchestrator logs a warning when {@code skip_allowlist} is non-empty.
     */
    @SuppressWarnings("unchecked")
    public List<String> getSkipAllowlist() {
        Object val = globalConfig.get("skip_allowlist");
        if (val instanceof List) {
            return ((List<?>) val).stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    /**
     * True when the enabled density gate lists non-empty {@code trusted_authors}. This is only used to log
     * guidance: matching uses git author email from metadata, not cryptographic identity.
     */
    public boolean usesTrustedAuthorsBypass() {
        return findGate("density")
                .filter(AIVConfig.GateConfig::isEnabled)
                .map(GateConfig::getConfig)
                .map(c -> c.get("trusted_authors"))
                .filter(AIVConfig::trustedAuthorsValueNonEmpty)
                .isPresent();
    }

    private static boolean trustedAuthorsValueNonEmpty(Object v) {
        if (v instanceof List<?> list) {
            return list.stream().anyMatch(o -> o != null && !o.toString().isBlank());
        }
        if (v instanceof String s) {
            return !s.isBlank();
        }
        return false;
    }

    /**
     * When true, stop at the first failing gate. Default is false (run all gates and report every failure).
     */
    public boolean isFailFast() {
        Object v = globalConfig.get("fail_fast");
        return v instanceof Boolean && (Boolean) v;
    }

    /**
     * Input configuration schema version. Defaults to 1 when omitted.
     */
    public int getSchemaVersion() {
        Object v = globalConfig.get("schema_version");
        if (v instanceof Number n) {
            return n.intValue();
        }
        return 1;
    }

    /**
     * Optional GitHub PR label applied when advisory (non-blocking) AI-slop findings are present.
     * Empty when unset. Used with CLI {@code --label-pr-on-advisory}.
     */
    public Optional<String> getAdvisoryPrLabel() {
        Object v = globalConfig.get("advisory_pr_label");
        if (v instanceof String s && !s.isBlank()) {
            return Optional.of(s.trim());
        }
        return Optional.empty();
    }

    /** Optional string from global config (e.g. {@code baseline: .aiv/baseline.txt}). */
    public Optional<String> getGlobalString(String key) {
        Object v = globalConfig.get(key);
        if (v instanceof String s && !s.isBlank()) {
            return Optional.of(s.trim());
        }
        return Optional.empty();
    }

    /** Boolean global setting; accepts YAML booleans and the strings {@code true}/{@code false}. */
    public boolean getGlobalBoolean(String key, boolean defaultValue) {
        Object v = globalConfig.get(key);
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof String s && ("true".equalsIgnoreCase(s.trim()) || "false".equalsIgnoreCase(s.trim()))) {
            return Boolean.parseBoolean(s.trim());
        }
        return defaultValue;
    }

    /** String-list global setting. Non-string entries are rendered with {@link Object#toString()}. */
    public List<String> getGlobalStringList(String key) {
        Object val = globalConfig.get(key);
        if (val instanceof List) {
            return ((List<?>) val).stream()
                    .filter(o -> o != null)
                    .map(Object::toString)
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    /** Opt-in label for selected deterministic findings. It does not assert AI authorship. */
    public Optional<String> getDeterministicFindingsPrLabel() {
        return firstConfiguredString("deterministic_findings_pr_label", "ai_slop_pr_label");
    }

    /** When true, publish or update one selected deterministic-findings comment on the pull request. */
    public boolean isDeterministicFindingsPrCommentEnabled() {
        return firstConfiguredBoolean("deterministic_findings_pr_comment", "ai_slop_pr_comment", false);
    }

    /** Gate IDs that qualify for the opt-in deterministic-findings label/comment. Empty means all failed gates. */
    public List<String> getDeterministicFindingsLabelGates() {
        return firstConfiguredList("deterministic_findings_label_gates", "ai_slop_label_gates");
    }

    /** Rule IDs or rule-family wildcards (for example {@code security.*}) qualifying for the selected findings. */
    public List<String> getDeterministicFindingsLabelRules() {
        return firstConfiguredList("deterministic_findings_label_rules", "ai_slop_label_rules");
    }

    /** @deprecated Use {@link #getDeterministicFindingsPrLabel()}. */
    @Deprecated
    public Optional<String> getAiSlopPrLabel() {
        return getDeterministicFindingsPrLabel();
    }

    /** @deprecated Use {@link #isDeterministicFindingsPrCommentEnabled()}. */
    @Deprecated
    public boolean isAiSlopPrCommentEnabled() {
        return isDeterministicFindingsPrCommentEnabled();
    }

    /** @deprecated Use {@link #getDeterministicFindingsLabelGates()}. */
    @Deprecated
    public List<String> getAiSlopLabelGates() {
        return getDeterministicFindingsLabelGates();
    }

    /** @deprecated Use {@link #getDeterministicFindingsLabelRules()}. */
    @Deprecated
    public List<String> getAiSlopLabelRules() {
        return getDeterministicFindingsLabelRules();
    }

    private Optional<String> firstConfiguredString(String canonicalKey, String legacyKey) {
        return getGlobalString(canonicalKey).or(() -> getGlobalString(legacyKey));
    }

    private boolean firstConfiguredBoolean(String canonicalKey, String legacyKey, boolean defaultValue) {
        return globalConfig.containsKey(canonicalKey)
                ? getGlobalBoolean(canonicalKey, defaultValue)
                : getGlobalBoolean(legacyKey, defaultValue);
    }

    private List<String> firstConfiguredList(String canonicalKey, String legacyKey) {
        return globalConfig.containsKey(canonicalKey)
                ? getGlobalStringList(canonicalKey)
                : getGlobalStringList(legacyKey);
    }

    /**
     * Gate ids whose advisory failures trigger {@link #getAdvisoryPrLabel()}. Empty means the
     * publisher default set ({@code design}, {@code invariant}, {@code density}, {@code cohesion}).
     */
    @SuppressWarnings("unchecked")
    public List<String> getAdvisoryLabelGates() {
        Object val = globalConfig.get("advisory_label_gates");
        if (val instanceof List) {
            return ((List<?>) val).stream()
                    .filter(o -> o != null)
                    .map(Object::toString)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    public static final class GateConfig {
        private final String id;
        private final boolean enabled;
        private final Map<String, Object> config;
        /** {@code fail} (default) fails CI when the gate fails; {@code warn} reports only (advisory). */
        private final String severity;

        public GateConfig(String id, boolean enabled, Map<String, Object> config) {
            this(id, enabled, config, "fail");
        }

        public GateConfig(String id, boolean enabled, Map<String, Object> config, String severity) {
            this.id = id;
            this.enabled = enabled;
            this.config = config == null ? Collections.emptyMap() : Map.copyOf(config);
            this.severity = normalizeSeverity(severity);
        }

        private static String normalizeSeverity(String s) {
            if (s == null || s.isBlank()) {
                return "fail";
            }
            return s.trim().toLowerCase();
        }

        public String getId() {
            return id;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public Map<String, Object> getConfig() {
            return config;
        }

        /** {@code fail} or {@code warn}. */
        public String getSeverity() {
            return severity;
        }

        /**
         * Resolve {@code config.rule_actions}. Exact rule IDs take precedence over family wildcards.
         * Supported actions are {@code fail}, {@code warn}, and {@code off}; invalid values fail closed.
         */
        public String resolveRuleAction(String ruleId, String defaultAction) {
            Object raw = config.get("rule_actions");
            if (!(raw instanceof Map<?, ?> actions) || ruleId == null) {
                return normalizeAction(defaultAction);
            }
            Object exact = actions.get(ruleId);
            if (exact != null) {
                return normalizeAction(exact.toString());
            }
            String best = null;
            int bestLength = -1;
            for (Map.Entry<?, ?> entry : actions.entrySet()) {
                String pattern = String.valueOf(entry.getKey());
                if (pattern.endsWith(".*") && ruleId.startsWith(pattern.substring(0, pattern.length() - 1))
                        && pattern.length() > bestLength) {
                    best = String.valueOf(entry.getValue());
                    bestLength = pattern.length();
                }
            }
            return best == null ? normalizeAction(defaultAction) : normalizeAction(best);
        }

        public boolean isRuleUnsuppressible(String ruleId) {
            Object raw = config.get("unsuppressible_rules");
            if (!(raw instanceof List<?> rules) || ruleId == null) {
                return false;
            }
            for (Object value : rules) {
                if (value == null) continue;
                String pattern = value.toString().trim();
                if (pattern.equals(ruleId)
                        || (pattern.endsWith(".*") && ruleId.startsWith(pattern.substring(0, pattern.length() - 1)))) {
                    return true;
                }
            }
            return false;
        }

        private static String normalizeAction(String action) {
            String normalized = action == null ? "fail" : action.trim().toLowerCase();
            if (!List.of("fail", "warn", "off").contains(normalized)) {
                throw new IllegalArgumentException("rule action must be fail, warn, or off: " + action);
            }
            return normalized;
        }
    }
}
