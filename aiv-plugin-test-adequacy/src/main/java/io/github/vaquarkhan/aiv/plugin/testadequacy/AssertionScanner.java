/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import io.github.vaquarkhan.aiv.model.Finding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds test functions introduced by the change whose body contains no assertion-like construct.
 *
 * <p>Research motivation: LLM-generated test suites are frequently superficial and pass while
 * discriminating nothing (SWE-Mutation; STING finds surviving mutants in 77% of SWE-bench Verified
 * instances). A test with no assertion, expectation, verification or exception check is the
 * cheapest deterministic proxy for that failure class. The scan is scoped to test functions whose
 * signature line was added by the diff, so pre-existing tests are never re-flagged.
 */
final class AssertionScanner {

    static final String RULE = "test-adequacy.assertion-free-test";

    private static final Pattern ASSERTION = Pattern.compile(
            "(?i)(assert|expect|verify|should|raises|throws|\\bfail\\s*\\(|(?-i:\\.Snapshot\\w*\\s*\\()|rejects|resolves"
                    + "|\\bto[A-Z]\\w*\\s*\\(|\\bcheck\\w*\\s*\\(|\\bok\\s*\\(|\\bequal\\w*\\s*\\(|\\bstrictEqual"
                    + "|\\bdeepEqual|\\bmatch\\w*\\s*\\(|\\bapprove\\w*\\s*\\(|\\bpanic\\s*\\(|\\bt\\.(error|fatal)\\w*\\s*\\("
                    + "|validate\\w*\\s*\\(|does_not_raise|doesNotThrow|must not (?:raise|throw)|no exception|\\.wait\\s*\\()");

    private static final Pattern JAVA_TEST_ANNOTATION = Pattern.compile(
            "^\\s*@(Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");
    private static final Pattern JAVA_DISABLED = Pattern.compile("^\\s*@(Disabled|Ignore)\\b");
    private static final Pattern PY_TEST_DEF = Pattern.compile("^(\\s*)(async\\s+)?def\\s+test\\w*\\s*\\(");
    private static final Pattern JS_TEST_CALL = Pattern.compile("^\\s*(it|test)(\\.only|\\.each\\([^)]*\\))?\\s*\\(");
    private static final Pattern GO_TEST_FUNC = Pattern.compile("^func\\s+Test\\w*\\s*\\(");
    private static final Pattern JAVA_METHOD_DECL = Pattern.compile(
            "^\\s*(?:(?:public|protected|private|static|final|synchronized|abstract|default)\\s+)*"
                    + "(?:<[^>]+>\\s+)?([\\w.<>\\[\\],?]+)\\s+(\\w+)\\s*\\(");
    private static final Set<String> JAVA_KEYWORDS = Set.of(
            "if", "for", "while", "switch", "catch", "return", "new", "throw", "else", "case", "yield");

    private AssertionScanner() {
    }

    static List<Finding> scan(String path, String content, boolean fileIsAdded, AddedLines added) {
        List<Finding> out = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return out;
        }
        String lower = TestPaths.norm(path).toLowerCase(Locale.ROOT);
        String[] lines = content.split("\n", -1);
        if (lower.endsWith(".java") || lower.endsWith(".kt") || lower.endsWith(".scala")) {
            scanJava(path, lines, fileIsAdded, added, out);
        } else if (lower.endsWith(".py")) {
            scanPython(path, lines, fileIsAdded, added, out);
        } else if (lower.endsWith(".go")) {
            scanBraceLanguage(path, lines, GO_TEST_FUNC, fileIsAdded, added, out);
        } else {
            scanBraceLanguage(path, lines, JS_TEST_CALL, fileIsAdded, added, out);
        }
        return out;
    }

    private static void scanJava(String path, String[] lines, boolean fileIsAdded, AddedLines added,
                                 List<Finding> out) {
        Set<String> assertingHelpers = null;
        for (int i = 0; i < lines.length; i++) {
            if (!JAVA_TEST_ANNOTATION.matcher(lines[i]).find()) {
                continue;
            }
            // Signature = first following line that is not another annotation or an annotation's
            // continuation line, e.g. @EnumSource(\n value = X.class,\n names = {"A"}).
            int sig = i + 1;
            int depth = parenDepth(lines[i]);
            while (sig < lines.length && (depth > 0 || lines[sig].trim().startsWith("@"))) {
                depth += parenDepth(lines[sig]);
                sig++;
            }
            if (sig >= lines.length) {
                break;
            }
            if (disabled(lines, i, sig) || !added.isAdded(path, lines[sig], fileIsAdded)) {
                continue;
            }
            String body = braceBody(lines, sig);
            if (body == null) {
                continue;
            }
            // @Test(expected = X.class) counts as an exception assertion; include the annotation line.
            String scope = lines[i] + "\n" + body;
            if (ASSERTION.matcher(scope).find()) {
                continue;
            }
            if (assertingHelpers == null) {
                assertingHelpers = assertingHelpers(lines);
            }
            if (!callsAny(body, assertingHelpers)) {
                out.add(finding(path, sig + 1, lines[sig]));
            }
        }
    }

    /**
     * Names of methods declared in the same file whose body asserts, directly or through another
     * same-file helper. A test that delegates to such a helper (a common JUnit idiom) is asserting.
     */
    static Set<String> assertingHelpers(String[] lines) {
        Map<String, String> bodies = new HashMap<>();
        for (int i = 0; i < lines.length; i++) {
            Matcher m = JAVA_METHOD_DECL.matcher(lines[i]);
            if (!m.find() || JAVA_KEYWORDS.contains(m.group(1))) {
                continue;
            }
            String body = braceBody(lines, i);
            if (body != null) {
                bodies.merge(m.group(2), body, (a, b) -> a + "\n" + b);
            }
        }
        Set<String> asserting = new HashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, String> e : bodies.entrySet()) {
                if (!asserting.contains(e.getKey())
                        && (ASSERTION.matcher(e.getValue()).find() || callsAny(e.getValue(), asserting))) {
                    asserting.add(e.getKey());
                    grew = true;
                }
            }
        }
        return asserting;
    }

    static boolean callsAny(String body, Set<String> names) {
        for (String name : names) {
            if (Pattern.compile("\\b" + Pattern.quote(name) + "\\s*\\(").matcher(body).find()) {
                return true;
            }
        }
        return false;
    }

    private static void scanPython(String path, String[] lines, boolean fileIsAdded, AddedLines added,
                                   List<Finding> out) {
        for (int i = 0; i < lines.length; i++) {
            Matcher m = PY_TEST_DEF.matcher(lines[i]);
            if (!m.find()) {
                continue;
            }
            if (!added.isAdded(path, lines[i], fileIsAdded)) {
                continue;
            }
            int indent = m.group(1).length();
            StringBuilder body = new StringBuilder(lines[i]).append('\n');
            int j = i + 1;
            // Multi-line signature: consume until the parameter list closes, so the "):" line at the
            // def's own indentation is not mistaken for the end of the body.
            int depth = parenDepth(lines[i]);
            while (depth > 0 && j < lines.length) {
                body.append(lines[j]).append('\n');
                depth += parenDepth(lines[j]);
                j++;
            }
            while (j < lines.length) {
                String l = lines[j];
                if (!l.isBlank() && leadingSpaces(l) <= indent) {
                    break;
                }
                body.append(l).append('\n');
                j++;
            }
            if (!ASSERTION.matcher(body).find()) {
                out.add(finding(path, i + 1, lines[i]));
            }
        }
    }

    private static void scanBraceLanguage(String path, String[] lines, Pattern start, boolean fileIsAdded,
                                          AddedLines added, List<Finding> out) {
        for (int i = 0; i < lines.length; i++) {
            if (!start.matcher(lines[i]).find()) {
                continue;
            }
            if (!added.isAdded(path, lines[i], fileIsAdded)) {
                continue;
            }
            String body = braceBody(lines, i);
            if (body != null && !ASSERTION.matcher(body).find()) {
                out.add(finding(path, i + 1, lines[i]));
            }
        }
    }

    /**
     * Text from the first {@code '{'} found on lines {@code [start, start+3)} to its matching {@code '}'}
     * (or EOF). Returns null when no opening brace is near the start line (abstract / interface / one-liner).
     */
    static String braceBody(String[] lines, int start) {
        int depth = 0;
        boolean opened = false;
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (!opened && i >= start + 3) {
                return null;
            }
            String line = lines[i];
            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                if (ch == '{') {
                    depth++;
                    opened = true;
                } else if (ch == '}') {
                    depth--;
                }
                if (opened) {
                    sb.append(ch);
                }
                if (opened && depth == 0) {
                    return sb.toString();
                }
            }
            if (opened) {
                sb.append('\n');
            }
        }
        return opened ? sb.toString() : null;
    }

    /** Net change in parenthesis depth contributed by {@code s} (opening minus closing). */
    /** True when the annotation block around a test (above or below its test annotation) disables it. */
    static boolean disabled(String[] lines, int testAnnotation, int sig) {
        int start = testAnnotation;
        while (start > 0 && lines[start - 1].trim().startsWith("@")) {
            start--;
        }
        for (int k = start; k < sig; k++) {
            if (JAVA_DISABLED.matcher(lines[k]).find()) {
                return true;
            }
        }
        return false;
    }

    static int parenDepth(String s) {
        int d = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                d++;
            } else if (c == ')') {
                d--;
            }
        }
        return d;
    }

    private static int leadingSpaces(String s) {
        int n = 0;
        while (n < s.length() && (s.charAt(n) == ' ' || s.charAt(n) == '\t')) {
            n++;
        }
        return n;
    }

    private static Finding finding(String path, int line, String sig) {
        return Finding.atLine(RULE, path, line,
                "Test added without any assertion/expectation/verification: '" + sig.trim()
                        + "' (a test that cannot fail proves nothing; add an assertion or remove it)");
    }
}
