/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestAdequacyGateTest {

    private static final String ASSERTING_TEST = """
            package x;
            class FooTest {
              @Test
              void works() {
                assertEquals(1, new Foo().value());
              }
            }
            """;

    private static final String ASSERTION_FREE_TEST = """
            package x;
            class FooTest {
              @Test
              void works() {
                new Foo().run();
              }
            }
            """;

    private static AIVContext ctx(Path ws, Map<String, Object> cfg, String rawDiff, ChangedFile... files) {
        var config = new AIVConfig(List.of(new AIVConfig.GateConfig(TestAdequacyGate.ID, true, cfg)), Map.of());
        return new AIVContext(ws, new Diff("main", "HEAD", List.of(files), rawDiff), config);
    }

    private static ChangedFile added(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, content);
    }

    private static ChangedFile modified(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, content);
    }

    @Test
    void registeredViaServiceLoaderAndId() {
        assertTrue(ServiceLoader.load(io.github.vaquarkhan.aiv.port.QualityGate.class).stream()
                .anyMatch(p -> p.type() == TestAdequacyGate.class));
        assertEquals("test-adequacy", new TestAdequacyGate().getId());
    }

    @Test
    void assertionFreeAddedTestFailsHard(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/test/java/x/FooTest.java", ASSERTION_FREE_TEST)));
        assertFalse(r.isPassed());
        assertTrue(r.blocksCi());
        assertEquals(1, r.getFindings().size());
        Finding f = r.getFindings().get(0);
        assertEquals(AssertionScanner.RULE, f.getRuleId());
        assertEquals(4, f.getStartLine());
        assertTrue(r.getMessage().contains("void works()"));
    }

    @Test
    void assertingTestPasses(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/test/java/x/FooTest.java", ASSERTING_TEST)));
        assertTrue(r.isPassed());
    }

    @Test
    void productionChangeWithoutAnyTestIsAdvisory(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/main/java/x/Foo.java", "class Foo {}"),
                added("README.md", "# docs")));
        assertFalse(r.isPassed());
        assertFalse(r.blocksCi());
        assertEquals(TestAdequacyGate.MISSING_RULE, r.getFindings().get(0).getRuleId());
        assertTrue(r.getMessage().contains("footest"));
    }

    @Test
    void commentOnlyProductionChangeNeedsNoTest(@TempDir Path ws) {
        String diff = """
                --- a/src/main/java/x/Foo.java
                +++ b/src/main/java/x/Foo.java
                @@ -1,3 +1,4 @@
                -/** Old doc. */
                +/**
                + * Returns the value; fixes a typo.
                + */
                +
                 class Foo {}
                """;
        ChangedFile foo = modified("src/main/java/x/Foo.java", "/**\n * doc\n */\nclass Foo {}");
        assertTrue(new TestAdequacyGate().evaluate(ctx(ws, Map.of(), diff, foo)).isPassed());
        GateResult strict = new TestAdequacyGate().evaluate(
                ctx(ws, Map.of("ignore_comment_only_changes", false), diff, foo));
        assertEquals(TestAdequacyGate.MISSING_RULE, strict.getFindings().get(0).getRuleId());
    }

    @Test
    void codeChangeNextToCommentStillNeedsTest(@TempDir Path ws) {
        String diff = """
                --- a/app/svc.py
                +++ b/app/svc.py
                @@ -1,2 +1,2 @@
                 # helper
                -RETRIES = 3
                +RETRIES = 5
                """;
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), diff,
                modified("app/svc.py", "# helper\nRETRIES = 5\n")));
        assertEquals(TestAdequacyGate.MISSING_RULE, r.getFindings().get(0).getRuleId());
    }

    @Test
    void productionChangeCoveredByTestInSameDiffPasses(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/main/java/x/Foo.java", "class Foo {}"),
                added("src/test/java/x/FooTest.java", ASSERTING_TEST)));
        assertTrue(r.isPassed());
    }

    @Test
    void productionChangeCoveredByExistingWorkspaceTestPasses(@TempDir Path ws) throws IOException {
        Files.createDirectories(ws.resolve("tests"));
        Files.writeString(ws.resolve("tests/test_foo.py"), "def test_a():\n    assert True\n");
        Files.createDirectories(ws.resolve("node_modules/pkg"));
        Files.writeString(ws.resolve("node_modules/pkg/bar.test.js"), "it('x', () => {})");
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                modified("pkg/foo.py", "def foo():\n    return 1\n"),
                modified("pkg/bar.py", "def bar():\n    return 1\n")));
        // foo covered by tests/test_foo.py; bar's only candidate lives under node_modules (skipped)
        assertFalse(r.isPassed());
        assertEquals(1, r.getFindings().size());
        assertEquals("pkg/bar.py", r.getFindings().get(0).getFilePath());
    }

    @Test
    void hardAndSoftFindingsAreCombinedIntoFail(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/main/java/x/Foo.java", "class Foo {}"),
                added("src/test/java/x/BarTest.java", ASSERTION_FREE_TEST)));
        assertTrue(r.blocksCi());
        assertEquals(2, r.getFindings().size());
    }

    @Test
    void configCanDisableEachCheck(@TempDir Path ws) {
        var files = new ChangedFile[]{
                added("src/main/java/x/Foo.java", "class Foo {}"),
                added("src/test/java/x/BarTest.java", ASSERTION_FREE_TEST)};
        assertTrue(new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("check_assertions", false, "require_tests", "false"), "", files)).isPassed());
        GateResult onlySoft = new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("check_assertions", "false"), "", files));
        assertFalse(onlySoft.blocksCi());
        assertFalse(onlySoft.isPassed());
        GateResult noLink = new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("check_test_references", false), "", files));
        assertTrue(noLink.blocksCi());
        assertEquals(2, noLink.getFindings().size());
    }

    @Test
    void changedTestsThatNeverMentionProductionSymbolsAreAdvisory(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/main/java/x/Widget.java", "class Widget { int n() { return 1; } }"),
                added("src/test/java/x/WidgetTest.java", ASSERTING_TEST)));
        assertFalse(r.isPassed());
        assertFalse(r.blocksCi());
        assertEquals(TestAdequacyGate.UNREFERENCED_RULE, r.getFindings().get(0).getRuleId());
        assertTrue(r.getMessage().contains("Widget"));
    }

    @Test
    void changedTestsThatMentionProductionSymbolsPass(@TempDir Path ws) {
        String linked = """
                class WidgetTest {
                  @Test
                  void works() {
                    assertEquals(1, new Widget().n());
                  }
                }
                """;
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("src/main/java/x/Widget.java", "class Widget { int n() { return 1; } }"),
                added("src/test/java/x/WidgetTest.java", linked)));
        assertTrue(r.isPassed());
    }

    @Test
    void unreferencedCheckSkipsWhenNoSymbolsOrNoTests() {
        assertNull(TestAdequacyGate.unreferencedChange(List.of(
                added("src/main/java/x/Foo.java", "class Foo {}"))));
        assertNull(TestAdequacyGate.unreferencedChange(List.of(
                added("README.md", "# x"),
                added("src/test/java/x/FooTest.java", ASSERTING_TEST))));
        assertNull(TestAdequacyGate.unreferencedChange(List.of(
                added("src/main/java/x/util.java", "class x {}"),
                added("src/test/java/x/UtilTest.java", ASSERTING_TEST))));
        assertFalse(TestSymbolIndex.mentionsAny(null, Set.of("Foo")));
        assertFalse(TestSymbolIndex.mentionsAny("assert true", Set.of()));
        assertFalse(TestSymbolIndex.mentions("x", null));
        assertFalse(TestSymbolIndex.mentions(null, "Foo"));
        assertTrue(TestSymbolIndex.symbols("a/Foo.java", null).contains("Foo"));
        assertTrue(TestSymbolIndex.symbols("Main.java", "class Main {}").isEmpty());
    }

    @Test
    void nonProductionCodeFilesAreNotAskedForTests(@TempDir Path ws) {
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), "",
                added("pkg/__init__.py", "from .a import b\n"),
                added("src/main/java/x/package-info.java", "package x;"),
                added("scripts/release.py", "print('x')\n")));
        assertTrue(r.isPassed());
    }

    @Test
    void gateAbsentFromConfigUsesDefaults(@TempDir Path ws) {
        var config = new AIVConfig(List.of(), Map.of());
        var context = new AIVContext(ws, new Diff("a", "b", List.of(
                added("src/test/java/x/FooTest.java", ASSERTION_FREE_TEST)), ""), config);
        assertFalse(new TestAdequacyGate().evaluate(context).isPassed());
    }

    @Test
    void addedLinesScopeToModifiedFiles(@TempDir Path ws) {
        String content = """
            class FooTest {
              @Test
              void old() {
                new Foo().run();
              }
              @Test
              void fresh() {
                new Foo().run();
              }
            }
            """;
        String rawDiff = """
            diff --git a/src/test/java/FooTest.java b/src/test/java/FooTest.java
            --- a/src/test/java/FooTest.java
            +++ b/src/test/java/FooTest.java
            @@ -5,0 +6,4 @@
            +  @Test
            +  void fresh() {
            +    new Foo().run();
            +  }
            """;
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of(), rawDiff,
                modified("src/test/java/FooTest.java", content)));
        assertEquals(1, r.getFindings().size());
        assertEquals(7, r.getFindings().get(0).getStartLine());
    }

    @Test
    void workspaceIndexHonorsLimitsAndFailures(@TempDir Path ws) throws IOException {
        Files.createDirectories(ws.resolve("tests"));
        Files.writeString(ws.resolve("tests/test_a.py"), "x");
        Files.writeString(ws.resolve("tests/test_b.py"), "x");
        Files.writeString(ws.resolve("tests/notes.txt"), "x");
        assertEquals(Set.of("test_a", "test_b"), TestAdequacyGate.indexWorkspaceTestStems(ws, 100));
        assertEquals(0, TestAdequacyGate.indexWorkspaceTestStems(ws, 0).size()); // budget exhausted at once
        assertTrue(TestAdequacyGate.indexWorkspaceTestStems(null, 10).isEmpty());
        assertTrue(TestAdequacyGate.indexWorkspaceTestStems(ws.resolve("nope"), 10).isEmpty());
        var prev = TestAdequacyGate.WALKER;
        TestAdequacyGate.WALKER = (p, v) -> {
            throw new IOException("boom");
        };
        try {
            assertTrue(TestAdequacyGate.indexWorkspaceTestStems(ws, 10).isEmpty());
        } finally {
            TestAdequacyGate.WALKER = prev;
        }
        GateResult r = new TestAdequacyGate().evaluate(ctx(ws, Map.of("max_workspace_files", 0), "",
                modified("pkg/a.py", "def a():\n    return 1\n")));
        assertFalse(r.isPassed());
    }

    @Test
    void helpersParseLooseTypes() {
        assertTrue(TestAdequacyGate.bool(null, true));
        assertFalse(TestAdequacyGate.bool("no", true));
        assertTrue(TestAdequacyGate.bool(Boolean.TRUE, false));
        assertEquals(7, TestAdequacyGate.intVal(7L, 1));
        assertEquals(1, TestAdequacyGate.intVal("7", 1));
    }

    // ---------------- TestPaths ----------------

    @Test
    void pathClassification() {
        assertTrue(TestPaths.isCodeFile("a/B.java"));
        assertTrue(TestPaths.isCodeFile("a\\b.py"));
        assertFalse(TestPaths.isCodeFile("types.d.ts"));
        assertFalse(TestPaths.isCodeFile("README.md"));
        assertFalse(TestPaths.isCodeFile(null));

        assertTrue(TestPaths.isTestPath("src/test/java/A.java"));
        assertTrue(TestPaths.isTestPath("tests/anything.py"));
        assertTrue(TestPaths.isTestPath("pkg/test_foo.py"));
        assertTrue(TestPaths.isTestPath("pkg/foo_test.go"));
        assertTrue(TestPaths.isTestPath("FooSpec.scala"));
        assertTrue(TestPaths.isTestPath("ui/foo.spec.ts"));
        assertTrue(TestPaths.isTestPath("lib/foo_spec.rb"));
        assertFalse(TestPaths.isTestPath("src/main/java/Foo.java"));

        assertTrue(TestPaths.isProductionCandidate("src/main/java/Foo.java"));
        assertFalse(TestPaths.isProductionCandidate("src/main/java/package-info.java"));
        assertFalse(TestPaths.isProductionCandidate("pkg/__init__.py"));
        assertFalse(TestPaths.isProductionCandidate("src/generated/Foo.java"));
        assertFalse(TestPaths.isProductionCandidate("docs/conf.txt"));
        assertFalse(TestPaths.isProductionCandidate("src/test/java/FooTest.java"));

        assertEquals("Foo.java", TestPaths.basename("Foo.java"));
        assertEquals("Makefile", TestPaths.stem("Makefile"));
        assertEquals("", TestPaths.norm(null));
        Set<String> stems = TestPaths.candidateTestStems("a/OrderService.java");
        assertTrue(stems.contains("orderservicetest"));
        assertTrue(stems.contains("test_orderservice"));
        assertTrue(stems.contains("orderservice.spec"));
    }

    // ---------------- AssertionScanner ----------------

    @Test
    void javaScannerEdgeCases() {
        AddedLines none = AddedLines.parse(null);
        // expected= on the annotation counts as an exception assertion; stacked annotations are skipped
        String ok = """
            @Test(expected = IllegalStateException.class)
            @DisplayName("x")
            void boom() {
              svc.run();
            }
            """;
        assertTrue(AssertionScanner.scan("ATest.java", ok, true, none).isEmpty());
        // annotation at EOF, and signature with no brace within 3 lines (interface default / abstract)
        String tail = "class T {\n  @Test\n";
        assertTrue(AssertionScanner.scan("ATest.java", tail, true, none).isEmpty());
        assertTrue(AssertionScanner.scan("ATest.java", "@Test", true, none).isEmpty());
        String abstractSig = "@Test\nvoid a();\n\n\n\nx\n";
        assertTrue(AssertionScanner.scan("ATest.java", abstractSig, true, none).isEmpty());
        // Kotlin, unmatched brace to EOF, no assertion
        String kt = "@Test\nfun t() {\n  svc.run()\n";
        assertEquals(1, AssertionScanner.scan("ATest.kt", kt, true, none).size());
        assertTrue(AssertionScanner.scan("ATest.java", "   ", true, none).isEmpty());
        assertTrue(AssertionScanner.scan("ATest.java", null, true, none).isEmpty());
        // MODIFIED file without diff index: nothing is "added", nothing flagged
        assertTrue(AssertionScanner.scan("ATest.java", ASSERTION_FREE_TEST, false, none).isEmpty());
    }

    @Test
    void javaTestDelegatingToAssertingHelperPasses() {
        AddedLines none = AddedLines.parse(null);
        // Regression from apache/iceberg#15818 (bench): assertions live in a private helper the tests call,
        // reached through a second helper, and an overload; statements that look like declarations are ignored.
        String delegating = """
            class SessionTest {
              @Test
              void closesProvider() {
                closeWith(mock(Session.class));
              }

              @Test
              void closesQuietly() {
                closeWith(mock(Session.class), true);
              }

              private void closeWith(Session s) {
                closeWith(s, false);
              }

              private void closeWith(Session s, boolean quiet) {
                run(s);
              }

              private void run(Session s) {
                s.close();
                verify(s).close();
              }

              private int size() {
                if (ready()) {
                  return compute(1);
                } else if (other()) {
                  return 2;
                }
                return 0;
              }

              abstract void pending();
            }
            """;
        assertTrue(AssertionScanner.scan("SessionTest.java", delegating, true, none).isEmpty());
        String helperWithoutAssertion = """
            class NoopTest {
              @Test
              void a() {
                helper();
              }

              private void helper() {
                svc.run();
              }
            }
            """;
        assertEquals(1, AssertionScanner.scan("NoopTest.java", helperWithoutAssertion, true, none).size());
        String[] lines = delegating.split("\n");
        assertEquals(Set.of("closeWith", "run", "closesProvider", "closesQuietly"),
                AssertionScanner.assertingHelpers(lines));
        assertFalse(AssertionScanner.callsAny("closeWithout(x)", Set.of("closeWith")));
        assertTrue(AssertionScanner.callsAny("closeWith (x)", Set.of("closeWith")));
    }

    @Test
    void javaTestCallingInheritedValidateHelperPasses() {
        AddedLines none = AddedLines.parse(null);
        // Regression from apache/iceberg#19464 and #17460 (bench): validation helpers live in a base class.
        String inherited = """
            class ScanTest extends ScanTestBase {
              @Test
              void fileColumn() {
                writeAndValidate(schema);
              }

              @Test
              void residuals() {
                validateTaskScanResiduals(scan, true);
              }
            }
            """;
        assertTrue(AssertionScanner.scan("ScanTest.java", inherited, true, none).isEmpty());
    }

    @Test
    void snapshotInATypeNameIsNotAnAssertion() {
        AddedLines none = AddedLines.parse(null);
        String callOnly = """
            class TestSnapshotRetention {
              @Test
              void countsExpiredSnapshots() {
                new SnapshotRetention(1000L).expiredCount(List.of(1L, 5000L), 5500L);
              }
            }
            """;
        assertEquals(1, AssertionScanner.scan("TestSnapshotRetention.java", callOnly, true, none).size());
        String goldenFile = """
            func TestRender(t *testing.T) {
            \tcupaloy.SnapshotT(t, render())
            }
            """;
        assertTrue(AssertionScanner.scan("render_test.go", goldenFile, true, none).isEmpty());
    }

    @Test
    void javaMultiLineAnnotationsAndDisabledTests() {
        AddedLines none = AddedLines.parse(null);
        // Regression from apache/iceberg#19266, #15903, #19039 (bench): annotation arguments span lines and
        // contain array braces; disabled overrides are intentionally empty.
        String multiLine = """
            class EnumTest {
              @ParameterizedTest
              @EnumSource(
                  value = Status.class,
                  names = {"ADDED", "EXISTING"})
              void rejects(Status status) {
                assertThatThrownBy(() -> run(status)).isInstanceOf(IllegalStateException.class);
              }

              @ParameterizedTest(
                  name = "{0}")
              @ValueSource(strings = {"a"})
              void noop(String s) {
                run(s);
              }
            }
            """;
        List<Finding> found = AssertionScanner.scan("EnumTest.java", multiLine, true, none);
        assertEquals(1, found.size());
        assertTrue(found.get(0).getMessage().contains("void noop(String s)"), found.get(0).getMessage());

        String disabled = """
            class ReadsTest extends ReadsTestBase {
              @Test
              @Override
              @Disabled // covered elsewhere
              void allNullNestedStruct() {}

              @Ignore
              @Test
              public void legacy() {}
            }
            """;
        assertTrue(AssertionScanner.scan("ReadsTest.java", disabled, true, none).isEmpty());
        String[] lines = disabled.split("\n");
        assertFalse(AssertionScanner.disabled(new String[] {"@Test", "void a() {}"}, 0, 1));
        assertTrue(AssertionScanner.disabled(lines, 7, 8));
    }

    @Test
    void pythonScanner() {
        AddedLines none = AddedLines.parse(null);
        String py = """
            import pytest

            def test_ok():
                with pytest.raises(ValueError):
                    boom()

            async def test_empty():
                x = 1

                y = 2
            def helper():
                pass
            class T:
                def test_method(self):
                    self.assertEqual(1, 1)
            """;
        List<Finding> out = AssertionScanner.scan("tests/test_x.py", py, true, none);
        assertEquals(1, out.size());
        assertEquals(7, out.get(0).getStartLine());
        // Regression from apache/airflow#73124 (bench): multi-line parametrized signature whose "):" sits at
        // the def's indentation must not end the body early (was a false positive).
        String multiLine = """
            @pytest.mark.parametrize("x", [1, 2])
            def test_projection(
                python_versions, backend_versions
            ):
                actual = [1]
                assert set(actual) == {1}
            """;
        assertTrue(AssertionScanner.scan("tests/test_m.py", multiLine, true, none).isEmpty());
        assertEquals(0, AssertionScanner.parenDepth("a(b(c))"));
        // not added -> skipped
        AddedLines idx = AddedLines.parse("+++ b/tests/test_x.py\n+def test_ok():\n");
        assertTrue(AssertionScanner.scan("tests/test_x.py", py, false, idx).isEmpty());
    }

    @Test
    void jsAndGoScanner() {
        AddedLines none = AddedLines.parse(null);
        String js = """
            describe('x', () => {
              it('asserts', () => {
                expect(1).toBe(1);
              });
              test.only('empty', async () => {
                await run();
              });
              it.each([1])('param %i', (n) => {
                run(n);
              });
            });
            """;
        List<Finding> out = AssertionScanner.scan("x.test.js", js, true, none);
        assertEquals(2, out.size());
        assertEquals(5, out.get(0).getStartLine());
        assertEquals(8, out.get(1).getStartLine());

        String go = """
            func TestOk(t *testing.T) {
              if got != want {
                t.Errorf("bad")
              }
            }
            func TestEmpty(t *testing.T) {
              run()
            }
            """;
        List<Finding> goOut = AssertionScanner.scan("a_test.go", go, true, none);
        assertEquals(1, goOut.size());
        assertEquals(6, goOut.get(0).getStartLine());
        // not added
        assertTrue(AssertionScanner.scan("a_test.go", go, false, none).isEmpty());
    }

    @Test
    void braceBodyHelper() {
        assertNull(AssertionScanner.braceBody(new String[]{"a", "b", "c", "d {", "}"}, 0));
        assertEquals("{ x }", AssertionScanner.braceBody(new String[]{"void a()", "{ x }"}, 0));
        assertNotNull(AssertionScanner.braceBody(new String[]{"{", "open"}, 0));
        assertNull(AssertionScanner.braceBody(new String[]{"no", "brace"}, 0));
    }

    // ---------------- AddedLines ----------------

    @Test
    void addedLinesParsing() {
        AddedLines a = AddedLines.parse("""
            --- a/x.py
            +++ b/x.py
            @@ -1 +1,2 @@
            +added
            
             context
            +++ /dev/null
            +ignored
            +++ b/dir\\y.py
            +other
            """);
        assertTrue(a.hasData());
        assertTrue(a.isAdded("x.py", "  added ", false));
        assertFalse(a.isAdded("x.py", "context", false));
        assertTrue(a.isAdded("dir/y.py", "other", false));
        assertTrue(a.isAdded("unknown.py", "anything", true));
        assertFalse(a.isAdded(null, null, false));
        AddedLines empty = AddedLines.parse("   ");
        assertFalse(empty.hasData());
        assertTrue(empty.isAdded("x", "y", true));
        assertFalse(empty.isAdded("x", "y", false));
        assertEquals(Set.of(1), a.addedLineNumbers("x.py"));
        assertEquals(Set.of(), a.addedLineNumbers("missing.py"));
        assertEquals(Set.of(), AddedLines.parse("+++ b/x.py\n@@ bad\n+added\n").addedLineNumbers("x.py"));
        assertEquals(Set.of(), AddedLines.parse("+++ b/x.py\n@@ -1 +abc @@\n+added\n").addedLineNumbers("x.py"));
        assertEquals(Set.of(), AddedLines.parse(null).addedLineNumbers(null));
    }

    @Test
    void coverageReportFlagsZeroHitAddedLines(@TempDir Path ws) throws IOException {
        Path jacoco = ws.resolve("jacoco.xml");
        Files.writeString(jacoco, """
                <report>
                  <package name="x">
                    <sourcefile name="Foo.java">
                      <line nr="1" mi="0" ci="0"/>
                      <line nr="2" mi="0" ci="4"/>
                    </sourcefile>
                  </package>
                </report>
                """);
        String diff = """
                --- a/src/main/java/x/Foo.java
                +++ b/src/main/java/x/Foo.java
                @@ -1,2 +1,2 @@
                +class Foo {
                 unchanged
                """;
        GateResult uncovered = new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("coverage_report", "jacoco.xml", "require_tests", false, "check_test_references", false),
                diff, modified("src/main/java/x/Foo.java", "class Foo {\nunchanged\n")));
        assertFalse(uncovered.blocksCi());
        assertEquals(TestAdequacyGate.UNCOVERED_RULE, uncovered.getFindings().get(0).getRuleId());
        assertTrue(uncovered.getMessage().contains("not a mutation check"));

        Files.writeString(jacoco, """
                <report><package name="x"><sourcefile name="Foo.java">
                <line nr="1" ci="3"/>
                </sourcefile></package></report>
                """);
        assertTrue(new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("coverage_report", "jacoco.xml", "require_tests", false, "check_test_references", false),
                diff, modified("src/main/java/x/Foo.java", "class Foo {\nunchanged\n"))).isPassed());

        Path lcov = ws.resolve("cov.info");
        Files.writeString(lcov, "SF:src/main/java/x/Foo.java\nDA:1,0\nDA:bad\nend_of_record\n");
        GateResult lcovHit = new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("coverage_report", "cov.info", "require_tests", false, "check_test_references", false),
                diff, modified("src/main/java/x/Foo.java", "class Foo {\n")));
        assertEquals(TestAdequacyGate.UNCOVERED_RULE, lcovHit.getFindings().get(0).getRuleId());

        assertTrue(new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("coverage_report", "missing.xml", "require_tests", false), "",
                modified("src/main/java/x/Foo.java", "class Foo {}"))).isPassed());
        assertTrue(new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("coverage_report", "../outside.xml", "require_tests", false), "",
                modified("src/main/java/x/Foo.java", "class Foo {}"))).isPassed());
        Files.writeString(ws.resolve("notes.txt"), "not coverage");
        assertTrue(new TestAdequacyGate().evaluate(ctx(ws,
                Map.of("coverage_report", "notes.txt", "require_tests", false), "",
                modified("src/main/java/x/Foo.java", "class Foo {}"))).isPassed());
        assertNull(CoverageIndex.load(null, "jacoco.xml"));
        assertNull(CoverageIndex.load(ws, 1));
        assertNull(CoverageIndex.load(ws, "  "));
        CoverageIndex suffix = CoverageIndex.parseLcov("SF:Foo.java\nDA:1,0,extra\nDA:x,1\nDA:2\n");
        assertEquals(0, suffix.hits("src/Foo.java", 1));
        assertNull(suffix.hits("src/Foo.java", 9));
        CoverageIndex xml = CoverageIndex.parseJacoco("<report><sourcefile name=\"A.java\"><line nr=\"\" ci=\"1\"/><line/></sourcefile></report>");
        assertNull(xml.hits("A.java", 1));
        CoverageIndex none = CoverageIndex.parseJacoco("<report></report>");
        assertNull(none.hits("A.java", 1));
        assertTrue(TestAdequacyGate.uncoveredChange(List.of(
                added("README.md", "x"),
                added("src/test/java/x/FooTest.java", ASSERTING_TEST),
                added("generated/Foo.java", "class Foo {}"),
                modified("src/main/java/x/Foo.java", "class Foo {}")), AddedLines.parse(""), none).isEmpty());
        CoverageIndex.Reader previous = CoverageIndex.READER;
        CoverageIndex.READER = file -> {
            throw new IOException("unreadable");
        };
        try {
            assertNull(CoverageIndex.load(ws, "jacoco.xml"));
        } finally {
            CoverageIndex.READER = previous;
        }
    }

    @Test
    void doesNotRaiseIdiomsCountAsVerification() {
        String py = """
                def test_waiter():
                    waiter.wait(timeout=5)

                def test_idempotent():
                    # must not raise
                    sync_once()

                def test_context():
                    with does_not_raise():
                        run_task()
                """;
        var res = new TestAdequacyGate().evaluate(ctx(Path.of("."), Map.of("require_tests", false), "",
                added("tests/test_smoke.py", py)));
        assertTrue(res.isPassed(), "does-not-raise idioms should not be flagged as assertion-free");
    }
}
