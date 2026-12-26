/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.invariant;

import io.github.vaquarkhan.aiv.model.*;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Vaquar Khan
 */
class InvariantGateTest {

    @Test
    void getId() {
        assertEquals("invariant", new InvariantGate().getId());
    }

    @Test
    void passesWhenNoJavaFiles() {
        var gate = new InvariantGate();
        var ctx = context(List.of());
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void passesWhenJavaFilesPresent() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "class A {}")));
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void ignoresBlankContentFiles() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("a.java", ChangedFile.ChangeType.MODIFIED, "   \n")));
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void failsOnMergeConflictMarker() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("a.java", ChangedFile.ChangeType.MODIFIED,
                "<<<<<<< HEAD\nclass A {}\n=======\nclass B {}\n>>>>>>> branch\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("Unresolved merge conflict block"));
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.merge-conflict".equals(f.getRuleId())));
    }

    @Test
    void markdownTableTbdIsNotAPlaceholder() {
        // apache/airflow#78686: TBD is the real cell value for an unreleased maintenance date.
        var gate = new InvariantGate();
        var r = gate.evaluate(context(List.of(new ChangedFile("README.md", ChangedFile.ChangeType.ADDED,
                "| 3 | 3.4.1 | Maintenance | Apr 22, 2025 | TBD | TBD |\n"))));
        assertTrue(r.isPassed(), r.getMessage());
    }

    @Test
    void failsOnPlaceholderMarker() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("a.java", ChangedFile.ChangeType.MODIFIED,
                "class A { // FIXME: finalize logic\n}\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("Placeholder marker"));
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.placeholder".equals(f.getRuleId())));
    }

    @Test
    void ignoresPreExistingPlaceholderWhenNotOnAddedLine() {
        var gate = new InvariantGate();
        String content = "// FIXME: legacy note\nclass A {\n  int x;\n}\n";
        String raw = """
                diff --git a/a.java b/a.java
                --- a/a.java
                +++ b/a.java
                @@ -1,2 +1,3 @@
                 // FIXME: legacy note
                 class A {
                +  int x;
                 }
                """;
        var diff = new Diff("main", "HEAD",
                List.of(new ChangedFile("a.java", ChangedFile.ChangeType.MODIFIED, content)), raw);
        var ctx = new AIVContext(Paths.get("."), diff, new AIVConfig(List.of(), java.util.Map.of()));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void failsOnPlaceholderOnlyWhenAddedInDiff() {
        var gate = new InvariantGate();
        String content = "class A {\n  // FIXME: new debt\n}\n";
        String raw = """
                diff --git a/a.java b/a.java
                --- a/a.java
                +++ b/a.java
                @@ -1,2 +1,3 @@
                 class A {
                +  // FIXME: new debt
                 }
                """;
        var diff = new Diff("main", "HEAD",
                List.of(new ChangedFile("a.java", ChangedFile.ChangeType.MODIFIED, content)), raw);
        var ctx = new AIVContext(Paths.get("."), diff, new AIVConfig(List.of(), java.util.Map.of()));
        assertFalse(gate.evaluate(ctx).isPassed());
    }

    @Test
    void failsOnAiProvenanceTrailerInSource() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("mod.py", ChangedFile.ChangeType.ADDED,
                "x = 1\nGenerated-by: ChatGPT\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.ai-provenance".equals(f.getRuleId())));
    }

    @Test
    void failsOnAiEditArtifactInCode() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("mod.py", ChangedFile.ChangeType.MODIFIED,
                "def handler():\n    do_work()\n    # ... rest of the existing code unchanged ...\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("AI edit-artifact"));
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.ai-edit-artifact".equals(f.getRuleId())));
    }

    @Test
    void catchesAssistantChatterAndSearchReplaceInCode() {
        var gate = new InvariantGate();
        var ctx1 = context(List.of(new ChangedFile("A.java", ChangedFile.ChangeType.ADDED,
                "// Here's the updated implementation\nclass A {}\n")));
        assertFalse(gate.evaluate(ctx1).isPassed());
        var ctx2 = context(List.of(new ChangedFile("b.js", ChangedFile.ChangeType.MODIFIED,
                "const x = 1;\n<<<<<<< SEARCH\nold\n>>>>>>> REPLACE\n")));
        assertFalse(gate.evaluate(ctx2).isPassed());
    }

    @Test
    void doesNotFlagElisionProseInDocs() {
        // Same phrase in a Markdown doc must NOT be flagged (prose, not code).
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("README.md", ChangedFile.ChangeType.MODIFIED,
                "The rest of the code remains unchanged in this example.\n")));
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void ignoresPreExistingAiEditWhenNotOnAddedLine() {
        var gate = new InvariantGate();
        String content = "# ... rest of the existing code unchanged ...\ndef f():\n  return 1\n";
        String raw = """
                diff --git a/mod.py b/mod.py
                --- a/mod.py
                +++ b/mod.py
                @@ -1,2 +1,3 @@
                 # ... rest of the existing code unchanged ...
                 def f():
                +  return 1
                """;
        var diff = new Diff("main", "HEAD",
                List.of(new ChangedFile("mod.py", ChangedFile.ChangeType.MODIFIED, content)), raw);
        var ctx = new AIVContext(Paths.get("."), diff, new AIVConfig(List.of(), java.util.Map.of()));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void failsOnPlaceholderTautologyTest() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("src/test/java/FooTest.java", ChangedFile.ChangeType.ADDED,
                "class FooTest { @Test void t() { assertTrue(true); } }\n")));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.placeholder-test".equals(f.getRuleId())));
    }

    @Test
    void placeholderTestIgnoresQuotedScenarioNamesInScala() {
        // Spark suites name scenarios in strings; "assert true" there is a description, not an assertion.
        assertPlaceholderTestPasses("sql/core/src/test/scala/org/apache/spark/sql/FilterSuite.scala", """
                test("SPARK-00001: filter pushdown should assert true for matching rows") {
                  val df = spark.range(10).filter("id = 1")
                  assert(df.count() == 1) // not assertTrue(true)
                }
                """);
        // apache/spark#60559 and #61550 (RewriteMergeIntoTableSuite): scenario names in a test table.
        assertPlaceholderTestPasses("sql/catalyst/src/test/scala/RewriteMergeIntoTableSuite.scala", """
                conditionKind <- Seq("raise error", "assert true", "division after throwable rejection")
                val condition = conditionKind match {
                  case "assert true" =>
                    AssertTrue(Literal(false))
                }
                """);
    }

    @Test
    void placeholderTestIgnoresQuotedTextInPython() {
        assertPlaceholderTestPasses("python/pyspark/tests/test_column.py", """
                @pytest.mark.parametrize("src", ["assert True", 'self.assertTrue(True)'])
                def test_rejects_tautologies(src):
                    \"\"\"assert True alone verifies nothing.\"\"\"
                    assert lint(src) == ["tautology"]  # assert True would always pass
                """);
    }

    @Test
    void placeholderTestIgnoresQuotedTextInJavaScript() {
        assertPlaceholderTestPasses("ui/src/app.test.js", """
                it("expect(true).toBe(true) is reported", () => {
                  const fixture = `expect(true).toBeTruthy()`;
                  expect(lint(fixture)).toEqual(["tautology"]); // expect(true).toBe(true)
                });
                """);
    }

    @Test
    void placeholderTestIgnoresQuotedTextInJava() {
        assertPlaceholderTestPasses("core/src/test/java/LintTest.java", """
                class LintTest {
                  @Test @DisplayName("assertTrue(true) is a tautology")
                  void t() {
                    String block = \"""
                        assertEquals(true, true)
                        \""";
                    assertEquals(List.of("tautology"), lint(block)); /* assertTrue(true) */
                  }
                }
                """);
    }

    @Test
    void placeholderTestStillFlagsExecutableTautologiesNextToStrings() {
        assertPlaceholderTestFails("tests/test_a.py", "def test_a():\n    x = \"assert True\"\n    assert True\n");
        assertPlaceholderTestFails("src/app.test.js", "it(\"name\", () => expect(true).toBe(true));\n");
        assertPlaceholderTestFails("src/test/java/ATest.java",
                "class ATest { @Test void t() { assertTrue(true); } } // \"quoted\"\n");
        assertPlaceholderTestFails("src/test/scala/ASuite.scala",
                "test(\"name\") { assertEquals(true, true) }\n");
    }

    @Test
    void placeholderTestOnModifiedFileUsesAddedLinesOnly() {
        String content = "class ATest {\n  // assertTrue(true) legacy\n  @Test void t() { assertTrue(true); }\n"
                + "  @DisplayName(\"assertTrue(true)\") void u() {}\n}\n";
        String quotedOnly = "diff --git a/src/test/java/ATest.java b/src/test/java/ATest.java\n"
                + "--- a/src/test/java/ATest.java\n+++ b/src/test/java/ATest.java\n@@ -1,3 +1,4 @@\n"
                + "+  @DisplayName(\"assertTrue(true)\") void u() {}\n";
        assertTrue(evaluateModified(content, quotedOnly).isPassed(), "quoted text on the added line");
        String realAssertion = "diff --git a/src/test/java/ATest.java b/src/test/java/ATest.java\n"
                + "--- a/src/test/java/ATest.java\n+++ b/src/test/java/ATest.java\n@@ -1,3 +1,4 @@\n"
                + "+  @Test void t() { assertTrue(true); }\n";
        assertFalse(evaluateModified(content, realAssertion).isPassed(), "tautology on the added line");
    }

    @Test
    void maskedMarkerFallsBackToWholeFileWithoutDiffData() {
        var needle = InvariantGate.PLACEHOLDER_TEST;
        AddedLineIndex empty = AddedLineIndex.fromRawDiff("");
        assertTrue(empty.maskedMarkerOnAddedLine("a.py", "assert True\n", "assert True\n", needle));
        AddedLineIndex other = AddedLineIndex.fromRawDiff("+++ b/other.py\n+x = 1\n");
        assertTrue(other.maskedMarkerOnAddedLine(null, "assert True", "assert True", needle));
        assertFalse(other.maskedMarkerOnAddedLine("missing.py", "s = 'assert True'", "s = '           '", needle));
    }

    private void assertPlaceholderTestPasses(String path, String content) {
        GateResult r = new InvariantGate().evaluate(context(List.of(
                new ChangedFile(path, ChangedFile.ChangeType.ADDED, content))));
        assertTrue(r.getFindings().stream().noneMatch(f -> "invariant.placeholder-test".equals(f.getRuleId())),
                () -> path + ": " + r.getMessage());
    }

    private void assertPlaceholderTestFails(String path, String content) {
        GateResult r = new InvariantGate().evaluate(context(List.of(
                new ChangedFile(path, ChangedFile.ChangeType.ADDED, content))));
        assertTrue(r.getFindings().stream().anyMatch(f -> "invariant.placeholder-test".equals(f.getRuleId())),
                path);
    }

    private GateResult evaluateModified(String content, String raw) {
        var diff = new Diff("main", "HEAD", List.of(new ChangedFile("src/test/java/ATest.java",
                ChangedFile.ChangeType.MODIFIED, content)), raw);
        return new InvariantGate().evaluate(new AIVContext(Paths.get("."), diff,
                new AIVConfig(List.of(), java.util.Map.of())));
    }

    @Test
    void doesNotFlagTautologyOutsideTestPath() {
        var gate = new InvariantGate();
        var ctx = context(List.of(new ChangedFile("src/main/java/Demo.java", ChangedFile.ChangeType.ADDED,
                "class Demo { boolean ok() { return assertTrue(true); } }\n")));
        assertTrue(gate.evaluate(ctx).isPassed());
    }

    @Test
    void isTestPathRecognizesCommonLayouts() {
        assertTrue(InvariantGate.isTestPath("src/test/java/FooTest.java"));
        assertTrue(InvariantGate.isTestPath("pkg/foo_test.go"));
        assertTrue(InvariantGate.isTestPath("web/app.spec.ts"));
        assertFalse(InvariantGate.isTestPath("src/main/java/Foo.java"));
        assertFalse(InvariantGate.isTestPath(null));
        assertFalse(InvariantGate.isTestPath("   "));
    }

    @Test
    void addedLineIndexHandlesDeletionAndFallbackPaths() {
        String raw = """
                diff --git a/gone.java b/gone.java
                --- a/gone.java
                +++ /dev/null
                @@ -1 +0,0 @@
                -class Gone {}
                diff --git a/other.java b/other.java
                --- a/other.java
                +++ b/other.java
                @@ -1 +1,2 @@
                 class Other {
                +  int y;
                 }
                """;
        AddedLineIndex idx = AddedLineIndex.fromRawDiff(raw);
        assertTrue(idx.hasData());
        assertTrue(idx.paths().contains("other.java"));
        assertFalse(idx.markerOnAddedLine("other.java", "   ", java.util.regex.Pattern.compile("FIXME")));
        // Path not present in index while other paths are: fall back to full-content scan.
        assertTrue(idx.markerOnAddedLine("missing.java", "// FIXME: debt\n",
                java.util.regex.Pattern.compile("(?i)\\bFIXME\\b")));
    }

    @Test
    void deletionOnlyFileDoesNotScanPreExistingContent() {
        // Regression from apache/iceberg#18841 (bench): a generated file lost lines only; an existing
        // docstring example "@xxxxxx.xxx" must not count as a new placeholder.
        String raw = "diff --git a/api.py b/api.py\n--- a/api.py\n+++ b/api.py\n@@ -1,3 +1,2 @@\n"
                + " keep\n-removed\n same\n";
        AddedLineIndex idx = AddedLineIndex.fromRawDiff(raw);
        assertFalse(idx.markerOnAddedLine("api.py", "keep\n\"user@xxxxxx.xxx\"\n",
                java.util.regex.Pattern.compile("(?i)\\b(TBD|FIXME|XXX)\\b")));
    }

    @Test
    void flagsModifiedFileWhenPathMissingFromRawDiffIndex() {
        var gate = new InvariantGate();
        String content = "class A { // FIXME: still scanned\n}\n";
        String raw = """
                diff --git a/other.java b/other.java
                --- a/other.java
                +++ b/other.java
                @@ -1 +1,2 @@
                 class Other {
                +  int y;
                 }
                """;
        var diff = new Diff("main", "HEAD",
                List.of(new ChangedFile("a.java", ChangedFile.ChangeType.MODIFIED, content)), raw);
        var ctx = new AIVContext(Paths.get("."), diff, new AIVConfig(List.of(), java.util.Map.of()));
        assertFalse(gate.evaluate(ctx).isPassed());
    }

    @Test
    void legacyConflictBlockOutsideAddedSurfaceDoesNotFail() {
        String content = "<<<<<<< HEAD\nlegacy\n=======\nlegacy-other\n>>>>>>> branch\nnew_line = 1\n";
        String raw = """
                diff --git a/mod.py b/mod.py
                --- a/mod.py
                +++ b/mod.py
                @@ -5,0 +6 @@
                +new_line = 1
                """;
        var diff = new Diff("main", "HEAD",
                List.of(new ChangedFile("mod.py", ChangedFile.ChangeType.MODIFIED, content)), raw);
        var ctx = new AIVContext(Paths.get("."), diff, new AIVConfig(List.of(), java.util.Map.of()));
        assertTrue(new InvariantGate().evaluate(ctx).isPassed());
    }

    @Test
    void conflictExampleInMarkdownDoesNotFail() {
        var file = new ChangedFile("docs/conflicts.md", ChangedFile.ChangeType.ADDED,
                "<<<<<<< HEAD\nleft\n=======\nright\n>>>>>>> branch\n");
        assertTrue(new InvariantGate().evaluate(context(List.of(file))).isPassed());
    }

    @Test
    void authoritativeUnexpectedGitlinkFails() {
        var file = gitlink("airflow", ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
        GateResult result = new InvariantGate().evaluate(context(List.of(file)));
        assertFalse(result.isPassed());
        assertTrue(result.getFindings().stream()
                .anyMatch(f -> "invariant.unexpected-gitlink".equals(f.getRuleId())));
    }

    @Test
    void callerAssertedGitlinkCannotProduceHardFinding() {
        var file = gitlink("airflow", ChangedFile.Provenance.CALLER_ASSERTED);
        assertTrue(new InvariantGate().evaluate(context(List.of(file))).isPassed());
    }

    @Test
    void approvedAuthoritativeGitlinkPasses() {
        var file = gitlink("vendor/approved", ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
        var cfg = new AIVConfig(List.of(new AIVConfig.GateConfig("invariant", true,
                java.util.Map.of("allowed_gitlinks", List.of("vendor/**")))), java.util.Map.of());
        var ctx = new AIVContext(Paths.get("."), new Diff("main", "HEAD", List.of(file), ""), cfg);
        assertTrue(new InvariantGate().evaluate(ctx).isPassed());
    }

    private ChangedFile gitlink(String path, ChangedFile.Provenance provenance) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, "", null,
                "000000", "160000", "0".repeat(40), "1".repeat(40),
                ChangedFile.ObjectType.GITLINK, ChangedFile.SourceCompleteness.COMPLETE, provenance);
    }

    private AIVContext context(List<ChangedFile> files) {
        var diff = new Diff("main", "HEAD", files, "");
        var config = new AIVConfig(List.of(), java.util.Map.of());
        return new AIVContext(Paths.get("."), diff, config);
    }
}
