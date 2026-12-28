/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.security;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * High-precision secret / credential leak tripwire on <em>added</em> lines only.
 * On and blocking with no config file; off when a config file omits it, so list it explicitly with
 * {@code gates: [{ id: security, enabled: true }]}.
 *
 * <p>Vendor prefixes and private-key headers are forever-on shapes. Generic assignment
 * and high-entropy password/secret values require an explicit keyword on the same line
 * so ordinary UUIDs / hashes in code do not fail the gate.
 */
public final class SecurityGate implements QualityGate {

    private static final Pattern AWS_ACCESS_KEY = Pattern.compile("(AKIA|ASIA)[0-9A-Z]{16}");
    private static final Pattern GITHUB_PAT = Pattern.compile("(ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,}");
    private static final Pattern GITHUB_FINE_PAT = Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{20,}\\b");
    private static final Pattern SLACK_TOKEN = Pattern.compile("xox[baprs]-[0-9A-Za-z-]{10,}");
    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----");
    private static final Pattern STRIPE_LIVE = Pattern.compile("\\bsk_live_[0-9a-zA-Z]{16,}\\b");
    private static final Pattern NPM_TOKEN = Pattern.compile("\\bnpm_[A-Za-z0-9]{20,}\\b");
    private static final Pattern GOOGLE_API_KEY = Pattern.compile("\\bAIza[0-9A-Za-z_\\-]{20,}\\b");
    private static final Pattern OPENAI_PROJ = Pattern.compile("\\bsk-proj-[A-Za-z0-9_\\-]{20,}\\b");
    private static final Pattern ANTHROPIC_KEY = Pattern.compile("\\bsk-ant-[A-Za-z0-9_\\-]{20,}\\b");
    private static final Pattern SENDGRID_KEY = Pattern.compile("\\bSG\\.[A-Za-z0-9_\\-]{16,}\\.[A-Za-z0-9_\\-]{16,}\\b");
    private static final Pattern GENERIC_ASSIGNED_SECRET = Pattern.compile(
            "(?i)\\b(api[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token)\\s*[=:]\\s*['\"]([^'\"]{12,})['\"]");
    /**
     * A value that names itself ("test-secret-key", "api_key_in_extra", "access_token"): lower-case
     * words only, one of which says what it stands for. Credentials are not spelled as words.
     */
    private static final Pattern SELF_DESCRIBING_VALUE = Pattern.compile(
            "(?=.*(key|token|secret|password|test|fake|dummy|sample|example|mock|sensitive|placeholder))"
                    + "[a-z]+(?:[-_ ][a-z]+)*");
    /**
     * A documented private-key shape whose body is elided: "\n...\n", "...", or "<your key>". The
     * newline may be written as an escape inside a string literal, doubled when the string holds JSON.
     */
    private static final Pattern PRIVATE_KEY_PLACEHOLDER = Pattern.compile("(?:\\\\+n|\\s)*(?:\\.\\.\\.|…|<)");
    /** Consecutive ascending characters ("123456", "abcdef") that a generated credential does not contain. */
    static final int SEQUENTIAL_RUN = 6;
    /** Keyword-bound high-entropy values (password / secret / token assignments). */
    private static final Pattern ENTROPY_ASSIGNMENT = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|secret|client_secret|private_token)\\s*[=:]\\s*['\"]([^'\"]{20,})['\"]");

    /** Minimum Shannon entropy (bits/char) for {@link #ENTROPY_ASSIGNMENT} values. */
    static final double ENTROPY_THRESHOLD = 4.5;

    /**
     * Lower entropy floor for {@link #GENERIC_ASSIGNED_SECRET}. A keyword plus a quoted value is a
     * strong signal, so the bar is lower than the high-entropy rule, but repetitive or low-entropy
     * fixture values (e.g. {@code "aaaaaaaaaaaa"}) are dropped rather than reported as leaks.
     */
    static final double ASSIGNED_SECRET_MIN_ENTROPY = 3.0;

    /**
     * Per-repository settings read from the gate's {@code config} map.
     *
     * <pre>
     * - id: security
     *   config:
     *     entropy_threshold: 4.5                 # bits/char for keyword-bound password/secret values
     *     disabled_rules: [high-entropy-secret]  # rule suffixes to skip
     *     allow_patterns: ["EXAMPLE_KEY_", "test-fixtures/"]   # regex; matching lines are ignored
     *     extra_patterns:                        # project tokens, rule id becomes security.&lt;key&gt;
     *       internal-token: "\\bINT-[A-Z0-9]{24}\\b"
     * </pre>
     */
    record Settings(double entropyThreshold, Set<String> disabled, List<Pattern> allow, Map<String, Pattern> extra) {

        static Settings from(Map<String, Object> cfg) {
            double threshold = cfg.get("entropy_threshold") instanceof Number n ? n.doubleValue() : ENTROPY_THRESHOLD;
            Set<String> disabled = new HashSet<>();
            for (String d : strings(cfg.get("disabled_rules"))) {
                disabled.add(d.toLowerCase(Locale.ROOT).replace("security.", ""));
            }
            List<Pattern> allow = new ArrayList<>();
            for (String regex : strings(cfg.get("allow_patterns"))) {
                allow.add(compile("security.allow_patterns", regex));
            }
            Map<String, Pattern> extra = new LinkedHashMap<>();
            if (cfg.get("extra_patterns") instanceof Map<?, ?> m) {
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        extra.put(e.getKey().toString().trim().toLowerCase(Locale.ROOT),
                                compile("security.extra_patterns." + e.getKey(), e.getValue().toString()));
                    }
                }
            }
            return new Settings(threshold, disabled, allow, extra);
        }

        boolean enabled(String rule) {
            return !disabled.contains(rule);
        }

        boolean allowed(String line) {
            for (Pattern p : allow) {
                if (p.matcher(line).find()) {
                    return true;
                }
            }
            return false;
        }
    }

    private static Pattern compile(String key, String regex) {
        try {
            return Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException(key + ": invalid regex '" + regex + "': " + e.getDescription(), e);
        }
    }

    static List<String> strings(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object o : list) {
                if (o != null && !o.toString().isBlank()) {
                    out.add(o.toString().trim());
                }
            }
        }
        return out;
    }

    @Override
    public String getId() {
        return "security";
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        List<String> failures = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        Map<String, Set<String>> added = parseAddedLines(context.getDiff().getRawDiff());
        Settings s = Settings.from(context.getConfig().findGate(getId()).map(g -> g.getConfig()).orElse(Map.of()));

        for (ChangedFile f : context.getDiff().getChangedFiles()) {
            String content = f.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            boolean scanAll = f.getChangeType() == ChangedFile.ChangeType.ADDED
                    || added.isEmpty()
                    || !added.containsKey(norm(f.getPath()));
            Set<String> lines = scanAll ? null : added.get(norm(f.getPath()));
            scan(f.getPath(), content, lines, s, failures, findings);
        }
        if (failures.isEmpty()) {
            return GateResult.pass(getId());
        }
        return GateResult.fail(getId(), String.join("\n", failures), findings);
    }

    private static void scan(String path, String content, Set<String> onlyAdded, Settings s,
                             List<String> failures, List<Finding> findings) {
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (onlyAdded != null && !onlyAdded.contains(line)) {
                continue;
            }
            if (s.allowed(line)) {
                continue;
            }
            for (Map.Entry<String, Pattern> e : s.extra().entrySet()) {
                if (e.getValue().matcher(line).find()) {
                    hit(path, i + 1, "security." + e.getKey(), "Project secret pattern '" + e.getKey()
                            + "' on added line in " + path, s, failures, findings);
                }
            }
            if (realToken(AWS_ACCESS_KEY, line)) {
                hit(path, i + 1, "security.aws-key", "AWS access key id on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(GITHUB_PAT, line) || realToken(GITHUB_FINE_PAT, line)) {
                hit(path, i + 1, "security.github-token", "GitHub token on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(SLACK_TOKEN, line)) {
                hit(path, i + 1, "security.slack-token", "Slack token on added line in " + path,
                        s, failures, findings);
            }
            Matcher key = PRIVATE_KEY.matcher(line);
            if (key.find() && !PRIVATE_KEY_PLACEHOLDER.matcher(line.substring(key.end())).lookingAt()
                    && hasKeyBody(lines, i, key.end())) {
                hit(path, i + 1, "security.private-key", "Private key block on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(STRIPE_LIVE, line)) {
                hit(path, i + 1, "security.stripe-live", "Stripe live secret key on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(NPM_TOKEN, line)) {
                hit(path, i + 1, "security.npm-token", "npm token on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(GOOGLE_API_KEY, line)) {
                hit(path, i + 1, "security.google-api-key", "Google API key on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(OPENAI_PROJ, line)) {
                hit(path, i + 1, "security.openai-key", "OpenAI project API key on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(ANTHROPIC_KEY, line)) {
                hit(path, i + 1, "security.anthropic-key", "Anthropic API key on added line in " + path,
                        s, failures, findings);
            }
            if (realToken(SENDGRID_KEY, line)) {
                hit(path, i + 1, "security.sendgrid-key", "SendGrid API key on added line in " + path,
                        s, failures, findings);
            }
            Matcher assigned = GENERIC_ASSIGNED_SECRET.matcher(line);
            while (assigned.find()) {
                String value = assigned.group(2);
                if (!SELF_DESCRIBING_VALUE.matcher(value).matches()
                        && !looksLikePlaceholder(value)
                        && shannonEntropy(value) >= ASSIGNED_SECRET_MIN_ENTROPY) {
                    hit(path, i + 1, "security.assigned-secret",
                            "Hard-coded secret assignment on added line in " + path, s, failures, findings);
                    break;
                }
            }
            Matcher ent = ENTROPY_ASSIGNMENT.matcher(line);
            if (ent.find()) {
                String value = ent.group(2);
                if (shannonEntropy(value) >= s.entropyThreshold() && !looksLikePlaceholder(value)) {
                    hit(path, i + 1, "security.high-entropy-secret",
                            "High-entropy secret assignment on added line in " + path, s, failures, findings);
                }
            }
        }
    }

    private static void hit(String path, int line, String rule, String msg, Settings s,
                            List<String> failures, List<Finding> findings) {
        if (!s.enabled(rule.substring("security.".length()))) {
            return;
        }
        failures.add(msg);
        findings.add(Finding.atLine(rule, path, line, msg));
    }

    /**
     * True when key data follows the PEM header: on the same line after a real or escaped line break,
     * or on the next non-blank line. Encrypted PEM may put {@code Proc-Type} and {@code DEK-Info} first.
     * A header constant with no body is not a leaked key.
     */
    static boolean hasKeyBody(String[] lines, int index, int headerEnd) {
        return hasSeparatedKeyBody(lines, index, headerEnd) || hasInlineOrQuotedKeyBody(lines, index, headerEnd);
    }

    private static boolean hasSeparatedKeyBody(String[] lines, int index, int headerEnd) {
        String rest = lines[index].substring(Math.min(headerEnd, lines[index].length()));
        String same = rest.replace("\\n", "\n");
        for (String part : same.split("\n", -1)) {
            if (isKeyData(part)) {
                return true;
            }
        }
        boolean encrypted = false;
        for (int j = index + 1; j < lines.length; j++) {
            String t = lines[j].trim();
            if (t.isEmpty() || t.equals("\"") || t.equals("'") || t.equals("+") || t.equals("\\")) {
                continue;
            }
            t = t.replaceAll("^[\"'+\\s]+|[\"'+,;\\s]+$", "");
            if (t.regionMatches(true, 0, "Proc-Type:", 0, 10) || t.regionMatches(true, 0, "DEK-Info:", 0, 9)) {
                encrypted = true;
                continue;
            }
            if (encrypted && t.isEmpty()) {
                continue;
            }
            return isKeyData(t);
        }
        return false;
    }

    static boolean isKeyData(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim().replaceAll("^[\"']+|[\"',;]+$", "");
        if (t.startsWith("MII") || t.startsWith("b3BlbnNzaC1rZXktdjE")) {
            return true;
        }
        return t.matches("[A-Za-z0-9+/=]{40,}");
    }

    /** True when {@code line} holds a match of {@code shape} that is not a documented or fixture value. */
    static boolean realToken(Pattern shape, String line) {
        Matcher m = shape.matcher(line);
        while (m.find()) {
            String token = m.group();
            if (!token.endsWith("EXAMPLE") && !hasSequentialRun(token, SEQUENTIAL_RUN)) {
                return true;
            }
        }
        return false;
    }

    /** Key data after the header on the same line, past escaped or real line breaks. */
    private static final Pattern INLINE_KEY_BODY = Pattern.compile("(?:\\\\+n|\\\\+r|\\s)*([A-Za-z0-9+/]{4,})");
    /** A whole line of base64 key data, optionally quoted or concatenated. */
    private static final Pattern KEY_BODY_LINE = Pattern.compile(
            "^[\\s\"'`+]*([A-Za-z0-9+/]{4,}={0,2})(?:\\\\+n)?[\"'`]?\\s*[,;+)]?\\s*$");
    /** Encrypted PEM keys carry these headers before the body. */
    private static final Pattern PEM_HEADER_LINE = Pattern.compile("^\\s*(?:Proc-Type|DEK-Info):");

    /**
     * True when base64 key data follows a private-key header. A header on its own is a constant that code
     * uses to recognize or build PEM text, not a leaked key. Key data starts with the DER sequence tag
     * ("MII"), the OpenSSH magic ("b3BlbnNzaC1rZXktdjE"), or is a long base64 run.
     */
    static boolean hasInlineOrQuotedKeyBody(String[] lines, int index, int headerEnd) {
        Matcher inline = INLINE_KEY_BODY.matcher(lines[index].substring(headerEnd));
        if (inline.lookingAt() && looksLikeKeyData(inline.group(1))) {
            return true;
        }
        for (int j = index + 1; j < lines.length && j <= index + 4; j++) {
            String next = lines[j];
            if (next.isBlank() || PEM_HEADER_LINE.matcher(next).find()) {
                continue;
            }
            Matcher body = KEY_BODY_LINE.matcher(next);
            return body.matches() && looksLikeKeyData(body.group(1));
        }
        return false;
    }

    private static boolean looksLikeKeyData(String data) {
        return data.startsWith("MII") || data.startsWith("b3BlbnNzaC1rZXktdjE") || data.length() >= 40;
    }

    static boolean hasSequentialRun(String s, int length) {
        int run = 1;
        for (int i = 1; i < s.length(); i++) {
            char prev = Character.toLowerCase(s.charAt(i - 1));
            char c = Character.toLowerCase(s.charAt(i));
            run = Character.isLetterOrDigit(c) && c == prev + 1 ? run + 1 : 1;
            if (run >= length) {
                return true;
            }
        }
        return false;
    }

    /** Shannon entropy in bits per character. */
    static double shannonEntropy(String s) {
        if (s == null || s.isEmpty()) {
            return 0.0;
        }
        int[] counts = new int[256];
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 256) {
                counts[c]++;
                n++;
            }
        }
        if (n == 0) {
            return 0.0;
        }
        double h = 0.0;
        for (int count : counts) {
            if (count == 0) {
                continue;
            }
            double p = (double) count / n;
            h -= p * (Math.log(p) / Math.log(2));
        }
        return h;
    }

    static boolean looksLikePlaceholder(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("example")
                || lower.contains("placeholder")
                || lower.contains("changeme")
                || lower.contains("your_")
                || lower.contains("xxx")
                || lower.matches("0+")
                || lower.matches("x+");
    }

    static Map<String, Set<String>> parseAddedLines(String rawDiff) {
        Map<String, Set<String>> map = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return map;
        }
        String current = null;
        for (String line : rawDiff.split("\n", -1)) {
            if (line.startsWith("+++ ")) {
                String rest = line.substring(4).trim();
                if (rest.startsWith("b/")) {
                    rest = rest.substring(2);
                }
                if ("/dev/null".equals(rest)) {
                    current = null;
                } else {
                    current = norm(rest);
                    map.computeIfAbsent(current, k -> new HashSet<>());
                }
                continue;
            }
            if (current == null) {
                continue;
            }
            if (line.startsWith("+") && !line.startsWith("+++")) {
                map.get(current).add(line.substring(1));
            }
        }
        return map;
    }

    private static String norm(String path) {
        return path == null ? "" : path.replace('\\', '/');
    }
}
