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

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeakenedTestsTest {

    private static final String TEST = "src/test/java/x/FooTest.java";

    private static String diff(String oldPath, String newPath, String... body) {
        return "diff --git a/" + oldPath + " b/" + newPath + "\n"
                + "--- " + (oldPath == null ? "/dev/null" : "a/" + oldPath) + "\n"
                + "+++ " + (newPath == null ? "/dev/null" : "b/" + newPath) + "\n"
                + "@@ -1,9 +1,9 @@\n" + String.join("\n", body) + "\n";
    }

    private static ChangedFile file(String path, ChangedFile.ChangeType type) {
        return new ChangedFile(path, type, "");
    }

    private static List<Finding> scan(String raw, ChangedFile... files) {
        return WeakenedTests.scan(raw, List.of(files));
    }

    @Test
    void removedTestWithoutReplacementIsReported() {
        List<Finding> f = scan(diff(TEST, TEST,
                " class FooTest {",
                "-  @Test",
                "-  void rejectsNegative() {",
                "-    assertThrows(IllegalArgumentException.class, () -> new Foo(-1));",
                "-  }",
                " }"));
        assertEquals(1, f.size());
        assertEquals(WeakenedTests.RULE, f.get(0).getRuleId());
        assertEquals(TEST, f.get(0).getFilePath());
        assertTrue(f.get(0).getMessage().contains("removes 1 test(s) and adds 0"), f.get(0).getMessage());
    }

    @Test
    void testMovedToAnotherFileIsNotReported() {
        String raw = diff(TEST, TEST, "-  @Test", "-  void a() {", "-    assertEquals(1, run());", "-  }")
                + diff(null, "src/test/java/x/BarTest.java",
                "+  @Test", "+  void a() {", "+    assertEquals(1, run());", "+  }");
        assertTrue(scan(raw).isEmpty());
    }

    @Test
    void deletedPythonTestFileCountsItsTests() {
        List<Finding> f = scan(diff("tests/test_dag.py", null,
                "-def test_loads():", "-    assert load() is not None"));
        assertEquals(1, f.size());
        assertEquals("tests/test_dag.py", f.get(0).getFilePath());
    }

    @Test
    void assertionsRemovedWithNoneAddedIsReported() {
        List<Finding> f = scan(diff(TEST, TEST,
                "   void works() {",
                "-    assertEquals(2, new Foo().value());",
                "+    new Foo().value();",
                "   }"));
        assertEquals(1, f.size());
        assertTrue(f.get(0).getMessage().contains("removes 1 assertion line(s)"), f.get(0).getMessage());
    }

    @Test
    void rewrittenAssertionIsNotReported() {
        assertTrue(scan(diff(TEST, TEST,
                "-    assertEquals(2, new Foo().value());",
                "+    assertThat(new Foo().value()).isEqualTo(2);")).isEmpty());
    }

    @Test
    void addedSkipAndFocusMarkersAreReportedWithLine() {
        List<Finding> java = scan(diff(TEST, TEST, " class FooTest {", "+  @Disabled(\"flaky\")", "   @Test"));
        assertEquals(1, java.size());
        assertEquals(2, java.get(0).getStartLine());
        assertTrue(java.get(0).getMessage().contains("@Disabled(\"flaky\")"));

        for (String marker : List.of(
                "+@pytest.mark.skip(reason=\"later\")", "+    pytest.skip(\"x\")", "+@unittest.skip(\"x\")",
                "+        self.skipTest(\"x\")", "+it.only('runs alone', () => {", "+describe.skip('x', () => {",
                "+xit('x', () => {", "+fdescribe('x', () => {", "+\tt.Skip(\"x\")", "+  @Ignore")) {
            assertEquals(1, scan(diff("tests/test_x.py", "tests/test_x.py", marker)).size(), marker);
        }
        for (String conditional : List.of("+@pytest.mark.skipif(sys.platform == 'win32', reason='posix')",
                "+@unittest.skipIf(True, 'x')", "+@unittest.skipUnless(True, 'x')")) {
            assertTrue(scan(diff("tests/test_x.py", "tests/test_x.py", conditional)).isEmpty(), conditional);
        }
    }

    @Test
    void conditionalSkipsAreNotReported() {
        String py = "tests/test_cli.py";
        assertTrue(scan(diff(py, py, "     if airflow_version < min_version:",
                "+        pytest.skip(f\"needs Airflow >= {min_version}\")")).isEmpty());
        assertTrue(scan(diff(py, py, "+    if fn is None:", "+        pytest.skip(\"missing\")")).isEmpty());
        assertTrue(scan(diff(py, py, "+    except ImportError:", "+        self.skipTest(\"no lib\")")).isEmpty());
        assertTrue(scan(diff("x_test.go", "x_test.go", "+\tif testing.Short() {", "+\t\tt.Skip(\"short\")")).isEmpty());
        String spec = "tests/e2e/asset.spec.ts";
        assertTrue(scan(diff(spec, spec,
                "+    test.skip(browserName !== \"chromium\", \"shared fixture\");")).isEmpty());
        assertTrue(scan(diff(spec, spec, "+  test.skip(({ browserName }) => browserName === 'webkit');")).isEmpty());
        assertEquals(1, scan(diff(spec, spec, "+    test.skip();")).size());
        assertEquals(1, scan(diff(spec, spec, "+test.skip(\"later\", async () => {")).size());
        assertEquals(1, scan(diff(py, py, "+    x = 1", "@@ -20,2 +20,2 @@", "+    pytest.skip(\"always\")")).size());
    }

    @Test
    void productionFilesAreIgnored() {
        assertTrue(scan(diff("src/main/java/x/Foo.java", "src/main/java/x/Foo.java",
                "-  @Test", "-    assertEquals(1, 2);", "+  @Disabled")).isEmpty());
    }

    @Test
    void deletedTestFileWithoutRawDiffIsReported() {
        List<Finding> f = scan("", file(TEST, ChangedFile.ChangeType.DELETED),
                file("src/main/java/x/Foo.java", ChangedFile.ChangeType.DELETED),
                file("src/test/java/x/BarTest.java", ChangedFile.ChangeType.MODIFIED));
        assertEquals(1, f.size());
        assertTrue(f.get(0).getMessage().startsWith("Test file deleted"));
        assertTrue(scan(null).isEmpty());
        assertTrue(scan(diff("README.md", "README.md", "+x"), file(TEST, ChangedFile.ChangeType.DELETED)).isEmpty());
    }

    @Test
    void parserHandlesHeadersHunksAndContext() {
        assertNull(WeakenedTests.headerPath("--- /dev/null", "a/"));
        assertEquals("x/A.java", WeakenedTests.headerPath("+++ x\\A.java", "b/"));
        assertEquals(0, WeakenedTests.hunkNewStart("@@ bad @@"));
        assertEquals(7, WeakenedTests.hunkNewStart("@@ -3,2 +7,4 @@"));

        String noHunk = "--- a/" + TEST + "\n+++ b/" + TEST + "\n+  @Disabled\n--- trailing";
        List<Finding> f = scan(noHunk);
        assertEquals(1, f.size());
        assertEquals(1, f.get(0).getStartLine());
        assertTrue(scan("-  @Test\n+  @Disabled\n").isEmpty());
    }

    @Test
    void gateReportsAdvisoryAndHonorsSwitch(@TempDir Path ws) {
        String raw = diff(TEST, TEST, "-  @Test", "-  void a() {", "-    assertEquals(1, run());", "-  }");
        ChangedFile changed = new ChangedFile(TEST, ChangedFile.ChangeType.MODIFIED, "class FooTest {}\n");
        GateResult on = gate(ws, Map.of(), raw, changed);
        assertFalse(on.blocksCi());
        assertTrue(on.getFindings().stream().anyMatch(x -> x.getRuleId().equals(WeakenedTests.RULE)));

        GateResult off = gate(ws, Map.of("check_weakened_tests", false), raw, changed);
        assertTrue(off.getFindings().stream().noneMatch(x -> x.getRuleId().equals(WeakenedTests.RULE)));
    }

    private static GateResult gate(Path ws, Map<String, Object> cfg, String raw, ChangedFile... files) {
        var config = new AIVConfig(List.of(new AIVConfig.GateConfig(TestAdequacyGate.ID, true, cfg)), Map.of());
        return new TestAdequacyGate().evaluate(new AIVContext(ws, new Diff("main", "HEAD", List.of(files), raw), config));
    }
}
