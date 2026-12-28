/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Test-adequacy gate.
 *
 * <ul>
 *   <li><b>{@code test-adequacy.assertion-free-test}</b> (hard): a test function introduced by the
 *   change has no assertion, expectation, verification or exception check. Deterministic, added-lines
 *   only. A test that cannot fail is not evidence.</li>
 *   <li><b>{@code test-adequacy.missing-tests}</b> (advisory): a production source file was added or
 *   modified, no test file is part of the change, and no conventionally named test for it exists in the
 *   workspace. Files whose diff only touches comments or blank lines are skipped unless
 *   {@code ignore_comment_only_changes} is false. This is a prompt for the reviewer, never a block on
 *   its own.</li>
 *   <li><b>{@code test-adequacy.unreferenced-change}</b> (advisory): production and test files both
 *   changed, but no changed test mentions a changed production symbol. Lexical linkage only; it does
 *   not prove the test would fail without the change.</li>
 *   <li><b>{@code test-adequacy.uncovered-change}</b> (advisory): an optional coverage report shows
 *   added production lines with zero hits. Missing or unreadable reports are skipped. Coverage is
 *   not a mutation check.</li>
 *   <li><b>{@code test-adequacy.weakened-test}</b> (advisory): the change removes more tests than it
 *   adds, removes assertions from a test file that gains none, or adds a skip or focus marker.</li>
 * </ul>
 *
 * Config keys: {@code check_assertions} (default true), {@code require_tests} (default true),
 * {@code check_test_references} (default true), {@code check_weakened_tests} (default true),
 * {@code ignore_comment_only_changes} (default true),
 * {@code coverage_report} (optional path),
 * {@code max_workspace_files} (default 20000).
 */
public final class TestAdequacyGate implements QualityGate {

    public static final String ID = "test-adequacy";
    static final String MISSING_RULE = "test-adequacy.missing-tests";
    static final String UNREFERENCED_RULE = "test-adequacy.unreferenced-change";
    static final String UNCOVERED_RULE = "test-adequacy.uncovered-change";

    private static final Set<String> SKIP_DIRS = Set.of(
            ".git", "node_modules", "target", "build", "dist", ".venv", "venv", "__pycache__", ".idea", "vendor");

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Map<String, Object> cfg = context.getConfig().findGate(ID)
                .map(g -> g.getConfig()).orElse(Map.of());
        boolean checkAssertions = bool(cfg.get("check_assertions"), true);
        boolean requireTests = bool(cfg.get("require_tests"), true);
        boolean checkTestReferences = bool(cfg.get("check_test_references"), true);
        boolean ignoreCommentOnly = bool(cfg.get("ignore_comment_only_changes"), true);
        int maxFiles = intVal(cfg.get("max_workspace_files"), 20000);

        AddedLines added = AddedLines.parse(context.getDiff().getRawDiff());
        Map<String, WeakenedTests.Churn> churn = ignoreCommentOnly
                ? WeakenedTests.parse(context.getDiff().getRawDiff()) : Map.of();
        List<ChangedFile> files = context.getDiff().getChangedFiles();

        Set<String> changedTestStems = new HashSet<>();
        List<String> changedTestContents = new ArrayList<>();
        for (ChangedFile f : files) {
            if (TestPaths.isCodeFile(f.getPath()) && TestPaths.isTestPath(f.getPath())) {
                changedTestStems.add(TestPaths.stem(TestPaths.basename(f.getPath())).toLowerCase(Locale.ROOT));
                if (f.getContent() != null && AssertionScanner.scan(f.getPath(), f.getContent(),
                        f.getChangeType() == ChangedFile.ChangeType.ADDED, added).isEmpty()) {
                    changedTestContents.add(f.getContent());
                }
            }
        }

        List<Finding> hard = new ArrayList<>();
        List<Finding> soft = new ArrayList<>();
        Set<String> workspaceStems = null;

        for (ChangedFile f : files) {
            String path = f.getPath();
            if (!TestPaths.isCodeFile(path)) {
                continue;
            }
            boolean isAdded = f.getChangeType() == ChangedFile.ChangeType.ADDED;
            if (TestPaths.isTestPath(path)) {
                if (checkAssertions) {
                    hard.addAll(AssertionScanner.scan(path, f.getContent(), isAdded, added));
                }
                continue;
            }
            if (!requireTests || !TestPaths.isProductionCandidate(path)) {
                continue;
            }
            WeakenedTests.Churn c = churn.get(TestPaths.norm(path));
            if (c != null && c.codeLines == 0) {
                continue;
            }
            Set<String> candidates = TestPaths.candidateTestStems(path);
            if (changedTestReferences(path, changedTestContents)) {
                continue;
            }
            if (intersects(candidates, changedTestStems)) {
                continue;
            }
            if (workspaceStems == null) {
                workspaceStems = indexWorkspaceTestStems(context.getWorkspace(), maxFiles);
            }
            if (intersects(candidates, workspaceStems)) {
                continue;
            }
            soft.add(Finding.atLine(MISSING_RULE, path, 1,
                    "Production file changed with no test in this change and no conventional test found "
                            + "(expected one of: " + String.join(", ", candidates) + ")"));
        }

        if (requireTests && checkTestReferences) {
            Finding unreferenced = unreferencedChange(files);
            if (unreferenced != null) {
                soft.add(unreferenced);
            }
        }

        if (bool(cfg.get("check_weakened_tests"), true)) {
            soft.addAll(WeakenedTests.scan(context.getDiff().getRawDiff(), files));
        }

        CoverageIndex coverage = CoverageIndex.load(context.getWorkspace(), cfg.get("coverage_report"));
        if (coverage != null) {
            soft.addAll(uncoveredChange(files, added, coverage));
        }

        if (!hard.isEmpty()) {
            List<Finding> all = new ArrayList<>(hard);
            all.addAll(soft);
            return GateResult.fail(ID, joinMessages(all), all);
        }
        if (!soft.isEmpty()) {
            return GateResult.advisory(ID, joinMessages(soft), soft);
        }
        return GateResult.pass(ID);
    }

    /** A changed test with a lexical reference to the production basename is evidence, regardless of file name. */
    static boolean changedTestReferences(String productionPath, List<String> testContents) {
        String base = TestPaths.stem(TestPaths.basename(productionPath));
        if (base.isBlank()) return false;
        Pattern symbol = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(base) + "(?![A-Za-z0-9_$])",
                Pattern.CASE_INSENSITIVE);
        return testContents.stream().anyMatch(content -> symbol.matcher(content).find());
    }

    static List<Finding> uncoveredChange(List<ChangedFile> files, AddedLines added, CoverageIndex coverage) {
        List<Finding> out = new ArrayList<>();
        for (ChangedFile f : files) {
            String path = f.getPath();
            if (!TestPaths.isCodeFile(path) || TestPaths.isTestPath(path) || !TestPaths.isProductionCandidate(path)) {
                continue;
            }
            Set<Integer> lines = added.addedLineNumbers(path);
            if (lines.isEmpty()) {
                continue;
            }
            Integer uncovered = null;
            for (int line : lines) {
                Integer hits = coverage.hits(path, line);
                if (hits != null && hits == 0) {
                    uncovered = line;
                    break;
                }
            }
            if (uncovered != null) {
                out.add(Finding.atLine(UNCOVERED_RULE, path, uncovered,
                        "Added production line " + uncovered + " has zero hits in the supplied coverage report. "
                                + "Evidence tier: coverage artifact. This is not a mutation check."));
            }
        }
        return out;
    }

    static Finding unreferencedChange(List<ChangedFile> files) {
        Set<String> symbols = new HashSet<>();
        List<ChangedFile> tests = new ArrayList<>();
        String firstProduction = null;
        for (ChangedFile f : files) {
            String path = f.getPath();
            if (!TestPaths.isCodeFile(path)) {
                continue;
            }
            if (TestPaths.isTestPath(path)) {
                tests.add(f);
                continue;
            }
            if (!TestPaths.isProductionCandidate(path)) {
                continue;
            }
            if (firstProduction == null) {
                firstProduction = path;
            }
            symbols.addAll(TestSymbolIndex.symbols(path, f.getContent()));
        }
        if (tests.isEmpty() || symbols.isEmpty() || firstProduction == null) {
            return null;
        }
        for (ChangedFile test : tests) {
            if (TestSymbolIndex.mentionsAny(test.getContent(), symbols)) {
                return null;
            }
        }
        return Finding.atLine(UNREFERENCED_RULE, firstProduction, 1,
                "Changed tests do not mention any changed production symbol ("
                        + String.join(", ", symbols) + "). Lexical check only; this is not a mutation test.");
    }

    private static boolean intersects(Set<String> a, Set<String> b) {
        for (String s : a) {
            if (b.contains(s)) {
                return true;
            }
        }
        return false;
    }

    static Set<String> indexWorkspaceTestStems(Path workspace, int maxFiles) {
        Set<String> stems = new HashSet<>();
        if (workspace == null || !Files.isDirectory(workspace)) {
            return stems;
        }
        int[] seen = {0};
        try {
            WALKER.walk(workspace, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    Path name = dir.getFileName();
                    if (name != null && SKIP_DIRS.contains(name.toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (++seen[0] > maxFiles) {
                        return FileVisitResult.TERMINATE;
                    }
                    String rel = workspace.relativize(file).toString();
                    if (TestPaths.isCodeFile(rel) && TestPaths.isTestPath(rel)) {
                        stems.add(TestPaths.stem(TestPaths.basename(rel)).toLowerCase(Locale.ROOT));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // Precision-first: an unreadable workspace yields no advisory, never a failure.
            return stems;
        }
        return stems;
    }

    /** Seam for tests (IO failure path). */
    @FunctionalInterface
    interface Walker {
        void walk(Path start, java.nio.file.FileVisitor<? super Path> visitor) throws IOException;
    }

    static Walker WALKER = Files::walkFileTree;

    private static String joinMessages(List<Finding> findings) {
        List<String> msgs = new ArrayList<>();
        for (Finding f : findings) {
            msgs.add(f.getFilePath() + ":" + f.getStartLine() + " " + f.getMessage());
        }
        return String.join("\n", msgs);
    }

    static boolean bool(Object v, boolean dflt) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof String s) {
            return Boolean.parseBoolean(s.trim());
        }
        return dflt;
    }

    static int intVal(Object v, int dflt) {
        if (v instanceof Number n) {
            return n.intValue();
        }
        return dflt;
    }
}
