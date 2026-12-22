/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Finds changes that weaken an existing test suite: tests removed without replacements, assertions
 * removed from a test file that gains none, and skip or focus markers added to tests.
 *
 * <p>Counting is over the whole change, so a test moved from one file to another (removed here, added
 * there) is not reported. The rule reads only the unified diff; it does not run the suite.
 */
final class WeakenedTests {

    static final String RULE = "test-adequacy.weakened-test";

    private static final Pattern TEST_DECL = Pattern.compile(
            "^\\s*@(Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b"
                    + "|^\\s*(async\\s+)?def\\s+test\\w*\\s*\\("
                    + "|^\\s*(it|test)(\\.each\\([^)]*\\))?\\s*\\("
                    + "|^func\\s+Test\\w*\\s*\\(");

    private static final Pattern SKIP_MARKER = Pattern.compile(
            "^\\s*@(Disabled|Ignore)\\b"
                    + "|@pytest\\.mark\\.skip\\b(?!if)"
                    + "|\\bpytest\\.skip\\s*\\("
                    + "|@unittest\\.skip\\b(?!If|Unless)"
                    + "|\\bself\\.skipTest\\s*\\("
                    + "|\\b(it|test|describe)\\.(skip|only)\\s*\\("
                    + "|^\\s*x(it|test|describe)\\s*\\("
                    + "|^\\s*f(it|describe)\\s*\\("
                    + "|\\bt\\.Skip(Now|f)?\\s*\\(");

    private static final Pattern RUNTIME_SKIP = Pattern.compile(
            "\\bpytest\\.skip\\s*\\(|\\bself\\.skipTest\\s*\\(|\\bt\\.Skip(Now|f)?\\s*\\(");
    private static final Pattern GUARD = Pattern.compile("^(?:if|elif|else|except)\\b.*:$|^(?:\\}\\s*else\\s*)?if\\b.*\\{$");
    /** First argument is neither a title string nor empty: a condition or a predicate callback. */
    private static final Pattern CONDITIONAL_TEST_SKIP = Pattern.compile(
            "\\b(?:it|test|describe)\\.skip\\s*\\(\\s*[^\\s)'\"`]");

    private static final Pattern ASSERTION = Pattern.compile(
            "\\bassert\\w*\\s*[(\\s]|\\bexpect\\s*\\(|\\bverify\\s*\\(|\\bassertThat\\w*\\s*\\("
                    + "|\\bpytest\\.raises\\s*\\(|\\bself\\.assert\\w+\\s*\\(|\\bt\\.(Error|Fatal)\\w*\\s*\\(");

    private WeakenedTests() {
    }

    static List<Finding> scan(String rawDiff, List<ChangedFile> files) {
        Map<String, Churn> byPath = parse(rawDiff);
        List<Finding> out = new ArrayList<>();
        int removedTests = 0;
        int addedTests = 0;
        String firstRemoval = null;
        for (Map.Entry<String, Churn> e : byPath.entrySet()) {
            String path = e.getKey();
            if (!isTestFile(path)) {
                continue;
            }
            Churn c = e.getValue();
            removedTests += c.removedTests;
            addedTests += c.addedTests;
            if (c.removedTests > 0 && firstRemoval == null) {
                firstRemoval = path;
            }
            if (c.removedAsserts > 0 && c.addedAsserts == 0 && c.removedTests == 0) {
                out.add(Finding.atLine(RULE, path, 1, "Change removes " + c.removedAsserts
                        + " assertion line(s) from this test file and adds none. Check that the test still "
                        + "checks the behavior."));
            }
            if (c.skipLine > 0) {
                out.add(Finding.atLine(RULE, path, c.skipLine, "Change adds a skip or focus marker to a test: '"
                        + c.skipText + "'. A skipped test cannot fail, and a focused test hides the others."));
            }
        }
        if (removedTests > addedTests) {
            out.add(0, Finding.atLine(RULE, firstRemoval, 1, "Change removes " + removedTests
                    + " test(s) and adds " + addedTests + ". Check that the coverage moved rather than "
                    + "disappeared."));
        }
        if (byPath.isEmpty()) {
            for (ChangedFile f : files) {
                if (f.getChangeType() == ChangedFile.ChangeType.DELETED && isTestFile(f.getPath())) {
                    out.add(Finding.atLine(RULE, f.getPath(), 1,
                            "Test file deleted. Check that the coverage moved rather than disappeared."));
                }
            }
        }
        return out;
    }

    static boolean isTestFile(String path) {
        return TestPaths.isCodeFile(path) && TestPaths.isTestPath(path);
    }

    /** Per-path counts from a unified diff. Removed lines are keyed by the old path. */
    static Map<String, Churn> parse(String rawDiff) {
        Map<String, Churn> map = new LinkedHashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return map;
        }
        String[] lines = rawDiff.split("\n", -1);
        String oldPath = null;
        String newPath = null;
        int nextNew = 0;
        String previous = "";
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("--- ") && i + 1 < lines.length && lines[i + 1].startsWith("+++ ")) {
                oldPath = headerPath(line, "a/");
                newPath = headerPath(lines[i + 1], "b/");
                i++;
                continue;
            }
            if (line.startsWith("@@")) {
                nextNew = hunkNewStart(line);
                previous = "";
                continue;
            }
            if (line.startsWith("-") && oldPath != null) {
                churn(map, oldPath).removed(line.substring(1));
            } else if (line.startsWith("+") && newPath != null) {
                churn(map, newPath).added(line.substring(1), nextNew, previous);
                previous = line.substring(1);
                nextNew++;
            } else if (line.startsWith(" ")) {
                previous = line.substring(1);
                nextNew++;
            }
        }
        return map;
    }

    private static Churn churn(Map<String, Churn> map, String path) {
        return map.computeIfAbsent(path, k -> new Churn());
    }

    static String headerPath(String header, String prefix) {
        String rest = header.substring(4).trim();
        if ("/dev/null".equals(rest)) {
            return null;
        }
        return TestPaths.norm(rest.startsWith(prefix) ? rest.substring(prefix.length()) : rest);
    }

    static int hunkNewStart(String header) {
        java.util.regex.Matcher m = Pattern.compile("\\+(\\d+)").matcher(header);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /**
     * A skip that applies only in some environments: a runtime skip call directly under an
     * {@code if}/{@code else}/{@code except}, or Playwright's {@code test.skip(condition, reason)}.
     * The test still runs, and can fail, everywhere else.
     */
    static boolean conditionalSkip(String text, String previous) {
        if (CONDITIONAL_TEST_SKIP.matcher(text).find()) {
            return true;
        }
        return RUNTIME_SKIP.matcher(text).find() && GUARD.matcher(previous.trim()).find();
    }

    /** Blank lines and lines that open, continue or close a comment. */
    static boolean isCommentOrBlank(String text) {
        String t = text.trim();
        return t.isEmpty() || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.startsWith("#");
    }

    static final class Churn {
        int removedTests;
        int addedTests;
        int removedAsserts;
        int addedAsserts;
        int skipLine;
        String skipText;
        int codeLines;

        void removed(String text) {
            if (!isCommentOrBlank(text)) {
                codeLines++;
            }
            if (TEST_DECL.matcher(text).find()) {
                removedTests++;
            }
            if (ASSERTION.matcher(text).find()) {
                removedAsserts++;
            }
        }

        void added(String text, int lineNo, String previous) {
            if (!isCommentOrBlank(text)) {
                codeLines++;
            }
            if (TEST_DECL.matcher(text).find()) {
                addedTests++;
            }
            if (ASSERTION.matcher(text).find()) {
                addedAsserts++;
            }
            if (skipLine == 0 && SKIP_MARKER.matcher(text).find() && !conditionalSkip(text, previous)) {
                skipLine = Math.max(lineNo, 1);
                skipText = text.trim();
            }
        }
    }
}
