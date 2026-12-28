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
                    + "|validate\\w*\\s*\\(|does_not_raise|doesNotThrow|must not (?:raise|throw)|no exception|\\.wait\\s*\\("
                    + "|\\bwarns\\s*\\(|\\bcheck\\s*=\\s*True\\b|(?:simplefilter|filterwarnings)\\s*\\(\\s*[\"']error|\\brequire\\.\\w+\\s*\\("
                    + "|\\bassume(?:That|True|False)\\s*\\(|\\brunTest\\s*\\(|\\btest[A-Z]\\w*\\s*\\()");
    private static final Pattern PY_DEF = Pattern.compile("^\\s*(async\\s+)?def\\s");
    private static final Pattern TRIPLE_QUOTE = Pattern.compile("\"\"\"|'''");
    private static final Pattern PY_DEF_NAME = Pattern.compile("^(\\s*)(?:async\\s+)?def\\s+(\\w+)\\s*\\(");
    private static final Pattern PY_SIGNATURE_END = Pattern.compile("^\\s*\\)\\s*(?:->.*)?:\\s*$");
    private static final Pattern PY_FIXTURE = Pattern.compile("^@(?:pytest\\.)?fixture\\b");
    /** A test whose name states that the call must not raise: the test fails by raising. */
    private static final Pattern NO_RAISE_NAME = Pattern.compile(
            "(?i)def\\s+test\\w*?(?:_passes(?:_|\\b)|_succeeds|_does_?not_|_do_not_|_not_(?:fail|raise|block|crash|require)"
                    + "|_no_(?:error|exception|warning|deprecation)|_without_error|_accepts?_|_allows?_|_ignores?_"
                    + "|_tolerates?_|_is_a_noop|_is_idempotent|_swallowed)");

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
        boolean[] sample = textBlockLines(lines);
        for (int i = 0; i < lines.length; i++) {
            if (sample[i] || !JAVA_TEST_ANNOTATION.matcher(lines[i]).find()) {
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
            if (!callsAny(body, assertingHelpers) && !smokeTest(body)) {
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
        boolean[] sample = textBlockLines(lines);
        for (int i = 0; i < lines.length; i++) {
            if (sample[i]) {
                continue;
            }
            Matcher m = JAVA_METHOD_DECL.matcher(lines[i]);
            if (!m.find() || JAVA_KEYWORDS.contains(m.group(1))) {
                continue;
            }
            String body = braceBody(lines, i);
            if (body != null) {
                bodies.merge(m.group(2), body, (a, b) -> a + "\n" + b);
            }
        }
        return asserting(bodies);
    }

    private static Set<String> asserting(Map<String, String> bodies) {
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
        Set<String> assertingHelpers = null;
        for (int i = 0; i < lines.length; i++) {
            Matcher m = PY_TEST_DEF.matcher(lines[i]);
            if (!m.find()) {
                continue;
            }
            if (!added.isAdded(path, lines[i], fileIsAdded)) {
                continue;
            }
            int indent = m.group(1).length();
            if (nestedInFunction(lines, i, indent) || fixture(lines, i, indent)
                    || NO_RAISE_NAME.matcher(lines[i]).find()) {
                continue;
            }
            String body = pythonBody(lines, i, indent);
            if (ASSERTION.matcher(body).find()) {
                continue;
            }
            if (assertingHelpers == null) {
                assertingHelpers = pythonAssertingHelpers(lines);
            }
            if (!callsAny(body.substring(body.indexOf('\n') + 1), assertingHelpers)) {
                out.add(finding(path, i + 1, lines[i]));
            }
        }
    }

    /** The def line at {@code i} plus every following line indented deeper than {@code indent}. */
    static String pythonBody(String[] lines, int i, int indent) {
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
        // A line inside a triple-quoted string (an unindented code fixture) does not end the body.
        boolean inString = false;
        while (j < lines.length) {
            String l = lines[j];
            if (!inString && !l.isBlank() && leadingSpaces(l) <= indent) {
                break;
            }
            Matcher quotes = TRIPLE_QUOTE.matcher(l);
            while (quotes.find()) {
                inString = !inString;
            }
            body.append(l).append('\n');
            j++;
        }
        return body.toString();
    }

    /** Names of functions in the same file that assert, directly or through another such function. */
    static Set<String> pythonAssertingHelpers(String[] lines) {
        Map<String, String> bodies = new HashMap<>();
        for (int i = 0; i < lines.length; i++) {
            Matcher m = PY_DEF_NAME.matcher(lines[i]);
            if (m.find() && !m.group(2).startsWith("test")) {
                String body = pythonBody(lines, i, m.group(1).length());
                bodies.merge(m.group(2), body.substring(body.indexOf('\n') + 1), (a, b) -> a + "\n" + b);
            }
        }
        return asserting(bodies);
    }

    /**
     * True when an enclosing scope of the def at {@code i} is a function: pytest collects module-level
     * functions and methods of module-level classes only, so a nested {@code def test_callback(): pass}
     * or a method of a class defined inside a test is a helper.
     */
    static boolean nestedInFunction(String[] lines, int i, int indent) {
        int scope = indent;
        for (int k = i - 1; k >= 0 && scope > 0; k--) {
            String l = lines[k];
            if (l.isBlank() || leadingSpaces(l) >= scope || PY_SIGNATURE_END.matcher(l).find()) {
                continue;
            }
            if (PY_DEF.matcher(l).find()) {
                return true;
            }
            scope = leadingSpaces(l);
        }
        return false;
    }

    /** True when the decorators directly above the def at {@code i} include a pytest fixture. */
    static boolean fixture(String[] lines, int i, int indent) {
        for (int k = i - 1; k >= 0; k--) {
            String l = lines[k];
            String t = l.trim();
            if (l.isBlank()) {
                return false;
            }
            if (leadingSpaces(l) > indent || t.startsWith(")") || t.startsWith("]")) {
                continue;
            }
            if (leadingSpaces(l) < indent || !t.startsWith("@")) {
                return false;
            }
            if (PY_FIXTURE.matcher(t).find()) {
                return true;
            }
        }
        return false;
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
            String body = start == JS_TEST_CALL ? jsCallbackBody(lines, i) : braceBody(lines, i);
            if (body != null && !ASSERTION.matcher(body).find()) {
                out.add(finding(path, i + 1, lines[i]));
            }
        }
    }

    /**
     * Lines whose first character sits inside a {@code """} text block. Sample tests embedded in a
     * text block are fixtures for the scanner, not tests the change introduced.
     */
    static boolean[] textBlockLines(String[] lines) {
        boolean[] inside = new boolean[lines.length];
        boolean inText = false;
        boolean inBlockComment = false;
        boolean inString = false;
        boolean inChar = false;
        boolean escape = false;
        for (int i = 0; i < lines.length; i++) {
            inside[i] = inText;
            String line = lines[i];
            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                char next = c + 1 < line.length() ? line.charAt(c + 1) : '\0';
                if (inBlockComment) {
                    if (ch == '*' && next == '/') {
                        inBlockComment = false;
                        c++;
                    }
                    continue;
                }
                if (inText) {
                    if (escape) {
                        escape = false;
                        continue;
                    }
                    if (ch == '\\') {
                        escape = true;
                        continue;
                    }
                    if (ch == '"' && next == '"' && c + 2 < line.length() && line.charAt(c + 2) == '"') {
                        inText = false;
                        c += 2;
                    }
                    continue;
                }
                if (inString || inChar) {
                    if (escape) {
                        escape = false;
                        continue;
                    }
                    if (ch == '\\') {
                        escape = true;
                        continue;
                    }
                    if (inString && ch == '"') {
                        inString = false;
                    } else if (inChar && ch == '\'') {
                        inChar = false;
                    }
                    continue;
                }
                if (ch == '/' && next == '/') {
                    break;
                }
                if (ch == '/' && next == '*') {
                    inBlockComment = true;
                    c++;
                    continue;
                }
                if (ch == '"' && next == '"' && c + 2 < line.length() && line.charAt(c + 2) == '"') {
                    inText = true;
                    c += 2;
                    continue;
                }
                if (ch == '"') {
                    inString = true;
                } else if (ch == '\'') {
                    inChar = true;
                }
            }
            if (!inText) {
                inString = false;
                inChar = false;
                escape = false;
            }
        }
        return inside;
    }

    /**
     * Text from the opening {@code '{'} of the declaration at {@code start} to its matching {@code '}'}
     * (or EOF). The opening brace may sit many lines below a multi-line signature. Braces inside strings,
     * character literals and comments do not count. Returns null when the declaration has no body
     * (abstract method, interface method, or a one-line signature that ends in {@code ;}).
     */
    static String braceBody(String[] lines, int start) {
        int depth = 0;
        boolean opened = false;
        StringBuilder sb = new StringBuilder();
        BraceScan scan = new BraceScan();
        for (int i = start; i < lines.length; i++) {
            String line = lines[i];
            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                if (!scan.code(line, c)) {
                    if (opened) {
                        for (int k = 0; k <= scan.skippedExtra; k++) {
                            sb.append(' ');
                        }
                    }
                    c += scan.skippedExtra();
                    continue;
                }
                if (!opened && ch == ';') {
                    return null;
                }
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
            scan.endLine();
            if (opened) {
                sb.append('\n');
            }
        }
        return opened ? sb.toString() : null;
    }

    /**
     * A Java/Scala/Kotlin test that runs the code under a {@code try}/{@code finally} and lets an
     * exception fail the test. Iceberg#18688 {@code analyzeCachedTemporaryViewColumns} is this style.
     */
    static boolean smokeTest(String body) {
        return body != null && Pattern.compile("\\btry\\b").matcher(body).find()
                && Pattern.compile("\\bfinally\\b").matcher(body).find()
                && Pattern.compile("\\b\\w+\\s*\\(").matcher(body).find();
    }

    /** Tracks string, character, and comment state while scanning braces. */
    private static final class BraceScan {
        private boolean inString;
        private boolean inChar;
        private boolean inLineComment;
        private boolean inBlockComment;
        private boolean escape;
        private boolean textBlock;
        private boolean template;
        private int skippedExtra;

        int skippedExtra() {
            int n = skippedExtra;
            skippedExtra = 0;
            return n;
        }

        boolean code(String line, int c) {
            skippedExtra = 0;
            char ch = line.charAt(c);
            char next = c + 1 < line.length() ? line.charAt(c + 1) : '\0';
            if (inLineComment) {
                return false;
            }
            if (inBlockComment) {
                if (ch == '*' && next == '/') {
                    inBlockComment = false;
                    skippedExtra = 1;
                }
                return false;
            }
            if (template) {
                if (escape) {
                    escape = false;
                } else if (ch == '\\') {
                    escape = true;
                } else if (ch == '`') {
                    template = false;
                }
                return false;
            }
            if (inString || inChar) {
                if (escape) {
                    escape = false;
                    return false;
                }
                if (ch == '\\') {
                    escape = true;
                    return false;
                }
                if (inString && textBlock && ch == '"' && next == '"'
                        && c + 2 < line.length() && line.charAt(c + 2) == '"') {
                    inString = false;
                    textBlock = false;
                    skippedExtra = 2;
                    return false;
                }
                if (inString && !textBlock && ch == '"') {
                    inString = false;
                } else if (inChar && ch == '\'') {
                    inChar = false;
                }
                return false;
            }
            if (ch == '/' && next == '/') {
                inLineComment = true;
                skippedExtra = 1;
                return false;
            }
            if (ch == '/' && next == '*') {
                inBlockComment = true;
                skippedExtra = 1;
                return false;
            }
            if (ch == '"' && next == '"' && c + 2 < line.length() && line.charAt(c + 2) == '"') {
                inString = true;
                textBlock = true;
                skippedExtra = 2;
                return false;
            }
            if (ch == '"') {
                inString = true;
                return false;
            }
            if (ch == '\'') {
                inChar = true;
                return false;
            }
            if (ch == '`') {
                template = true;
                return false;
            }
            return true;
        }

        void endLine() {
            inLineComment = false;
            if (!textBlock) {
                inString = false;
                inChar = false;
                if (!template) {
                    escape = false;
                }
            }
        }
    }

    /**
     * Body of the callback passed to {@code test(...)} / {@code it(...)}: the block after the first
     * {@code =>} or {@code function(...)}, so a destructured parameter such as {@code async ({ page }) =>}
     * is not mistaken for the body. An expression-bodied arrow returns the rest of its line.
     */
    static String jsCallbackBody(String[] lines, int start) {
        for (int i = start; i < Math.min(lines.length, start + 10); i++) {
            String line = lines[i];
            int arrow = line.indexOf("=>");
            int fn = line.indexOf("function");
            int from = arrow >= 0 ? arrow + 2 : fn >= 0 ? line.indexOf(')', fn) + 1 : -1;
            if (from <= 0) {
                continue;
            }
            String tail = line.substring(from).trim();
            if (!tail.startsWith("{")) {
                return tail;
            }
            String[] rest = new String[lines.length - i];
            rest[0] = line.substring(line.indexOf('{', from));
            System.arraycopy(lines, i + 1, rest, 1, rest.length - 1);
            return braceBody(rest, 0);
        }
        return braceBody(lines, start);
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
