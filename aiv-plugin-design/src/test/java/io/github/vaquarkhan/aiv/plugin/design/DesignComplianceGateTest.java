/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.design;

import io.github.vaquarkhan.aiv.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Vaquar Khan
 */
class DesignComplianceGateTest {

    @Test
    void getId() {
        assertEquals("design", new DesignComplianceGate().getId());
    }

    @Test
    void lineOfCaseInsensitiveSubstringEdgeCases() throws Exception {
        Method m = DesignComplianceGate.class.getDeclaredMethod("lineOfCaseInsensitiveSubstring", String.class, String.class);
        m.setAccessible(true);
        assertEquals(1, (int) m.invoke(null, "hello world", ""));
        assertEquals(1, (int) m.invoke(null, "hello world", null));
        assertEquals(1, (int) m.invoke(null, "hello world", "nomatch"));
        assertEquals(2, (int) m.invoke(null, "a\nb", "b"));
    }

    @Test
    void containsPatternCoversBlankAndFallbackBranches() throws Exception {
        Method m = DesignComplianceGate.class.getDeclaredMethod("containsPattern", String.class, String.class);
        m.setAccessible(true);
        assertFalse((boolean) m.invoke(null, null, "abc"));
        assertFalse((boolean) m.invoke(null, "abc", "   "));
        assertFalse((boolean) m.invoke(null, "alpha beta", "pha b"));
        assertTrue((boolean) m.invoke(null, "alpha beta", "alpha beta"));
    }

    @Test
    void readsDesignRulesFromFrozenPolicyWorkspace(@TempDir Path dir) throws Exception {
        Path source = dir.resolve("source");
        Path policy = dir.resolve("policy");
        Files.createDirectories(source.resolve(".aiv"));
        Files.createDirectories(policy.resolve(".aiv"));
        Files.writeString(source.resolve(".aiv/design-rules.yaml"), "constraints: []\n");
        Files.writeString(policy.resolve(".aiv/design-rules.yaml"), """
                constraints:
                  - id: frozen
                    keywords: [java]
                    forbidden_calls: [System.exit]
                """);
        Diff diff = new Diff("main", "HEAD", List.of(new ChangedFile("Main.java",
                ChangedFile.ChangeType.ADDED, "class Main { void x(){ System.exit(1); } }")), "");
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig("design", true, Map.of())), Map.of());
        GateResult result = new DesignComplianceGate().evaluate(
                new AIVContext(source, policy, diff, config, Map.of()));
        assertFalse(result.isPassed());
        assertTrue(result.getMessage().contains("frozen"));
    }

    @Test
    void defaultMissingRulesFileIsOptional(@TempDir Path dir) {
        Diff diff = new Diff("main", "HEAD", List.of(
                new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "class A {}")), "");
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig("design", true, Map.of())), Map.of());
        assertTrue(new DesignComplianceGate().evaluate(new AIVContext(dir, diff, config)).isPassed());
    }

    @Test
    void configuredMissingRulesFailClosed(@TempDir Path dir) {
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "anything")), ".aiv/nonexistent.yaml");
        assertThrows(IllegalArgumentException.class, () -> gate.evaluate(ctx));
    }

    @Test
    void usesDefaultRulesPathWhenGateConfigOmitsKey(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: forbid-exit
                keywords: []
                forbidden_calls: [System.exit]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var diff = new Diff("main", "HEAD", List.of(new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "class A { void x(){ System.exit(1);} }")), "");
        var config = new AIVConfig(
                List.of(new AIVConfig.GateConfig("design", true, Map.of())),
                Map.of()
        );
        var ctx = new AIVContext(dir.toAbsolutePath(), diff, config);
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
    }

    @Test
    void failsWhenForbiddenCallPresent(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: test
                keywords: []
                forbidden_calls: [table.removeSnapshots]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "x.table.removeSnapshots()")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("Forbidden"));
        assertFalse(r.getFindings().isEmpty());
        assertTrue(r.getFindings().get(0).getRuleId().startsWith("design.forbidden."));
    }

    @Test
    void passesWhenConstraintDoesNotApply(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: test
                keywords: [ExpireSnapshots]
                forbidden_calls: [removeSnapshots]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "public void bar() {}")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void validatesPythonWhenInExtensions(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: no-eval
                keywords: []
                forbidden_calls: [eval(]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = contextWithExtensions(dir, List.of(new ChangedFile("main.py", ChangedFile.ChangeType.ADDED, "x = eval('1+1')")), ".aiv/design-rules.yaml", List.of(".java", ".py"));
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
    }

    @Test
    void failsWhenRequiredCallMissing(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: snapshot-expiration
                keywords: []
                forbidden_calls: []
                required_calls: [ExpireSnapshots]
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("a.java", ChangedFile.ChangeType.ADDED, "public class Foo {}")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("Required"));
        assertTrue(r.getFindings().stream().anyMatch(f -> f.getRuleId().startsWith("design.required.")));
    }

    @Test
    void appliesConstraintWhenKeywordMatchesPath(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: forbid-exit
                keywords: [Main]
                forbidden_calls: [System.exit]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED, "class Main { void x(){ System.exit(1); } }")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
        assertTrue(r.getMessage().contains("Forbidden"));
    }

    @Test
    void ignoresNonMatchingExtensions(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: forbid-exit
                keywords: []
                forbidden_calls: [System.exit]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("README.md", ChangedFile.ChangeType.ADDED, "System.exit(1)")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void passesWhenForbiddenListDoesNotMatch(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: forbid-foo
                keywords: []
                forbidden_calls: [foo()]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED, "class Main { void x(){} }")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void forbiddenCallUsesTokenAwareMatching(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: forbid-remove
                keywords: []
                forbidden_calls: [remove]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED,
                "class Main { void x(){ table.removeSnapshots(); } }")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void passesWhenRequiredCallPresent(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: require-foo
                keywords: []
                forbidden_calls: []
                required_calls: [Foo.bar]
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED, "class Main { void x(){ Foo.bar(); } }")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void requiredCallUsesTokenAwareMatching(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: require-expire
                keywords: []
                forbidden_calls: []
                required_calls: [ExpireSnapshots]
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("Main.java", ChangedFile.ChangeType.ADDED,
                "class Main { void x(){ ExpireSnapshotsV2.run(); } }")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertFalse(r.isPassed());
    }

    @Test
    void phraseForbiddenCallUsesPhraseBoundary(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: ai-markers
                keywords: []
                forbidden_calls: ["Generated by AI"]
                required_calls: []
            """);
        var gate = new DesignComplianceGate();
        var ctx = context(dir, List.of(new ChangedFile("main.py", ChangedFile.ChangeType.ADDED,
                "This text was generated by ai doctor notes.")), ".aiv/design-rules.yaml");
        var r = gate.evaluate(ctx);
        assertTrue(r.isPassed());
    }

    @Test
    void forbiddenCallOnUnchangedLinesDoesNotFailScopedDiff(@TempDir Path dir) throws Exception {
        writeExitRule(dir);
        String content = "class A {\n  void x() { System.exit(1); }\n  void y() {}\n}\n";
        String raw = """
                diff --git a/src/A.java b/src/A.java
                --- a/src/A.java
                +++ b/src/A.java
                @@ -2,2 +2,2 @@
                   void x() { System.exit(1); }
                -  void z() {}
                +  void y() {}
                """;
        GateResult r = evaluateScoped(dir, content, raw);
        assertTrue(r.isPassed(), r.getMessage());
    }

    @Test
    void forbiddenCallOnAddedLineFailsScopedDiffAtThatLine(@TempDir Path dir) throws Exception {
        writeExitRule(dir);
        String content = "class A {\n  void x() {}\n  void y() { System.exit(2); }\n}\n";
        String raw = """
                --- a/src/A.java
                +++ b/src/A.java
                @@ -1,3 +1,4 @@
                 class A {
                   void x() {}
                +  void y() { System.exit(2); }
                 }
                """;
        GateResult r = evaluateScoped(dir, content, raw);
        assertFalse(r.isPassed());
        assertEquals("design.forbidden.forbid-exit", r.getFindings().get(0).getRuleId());
        assertEquals(3, r.getFindings().get(0).getStartLine());
    }

    @Test
    void forbiddenMentionAddedInJavaCommentIsIgnoredWhenScoped() {
        List<AddedDiffLines.Line> added = List.of(new AddedDiffLines.Line(4, "  // never call System.exit here"));
        assertEquals(-1, DesignComplianceGate.firstAddedLineMatching("A.java", added, "System.exit", false));
        assertEquals(4, DesignComplianceGate.firstAddedLineMatching("A.java", added, "System.exit", true));
    }

    @Test
    void addedDiffLinesParsesHunksAndSkipsDeletedFiles() {
        String raw = String.join("\n",
                "+ stray before any header",
                "--- a/old.txt",
                "+++ /dev/null",
                "@@ -1 +0,0 @@",
                "-gone",
                "--- a/x/B.java",
                "+++ x/B.java",
                "+ before hunk",
                "@@ -5,3 +5,3 @@",
                " keep",
                "-removed",
                "+added",
                "\\ No newline at end of file",
                "+next");
        Map<String, List<AddedDiffLines.Line>> map = AddedDiffLines.parse(raw);
        assertEquals(List.of(new AddedDiffLines.Line(6, "added"), new AddedDiffLines.Line(7, "next")),
                map.get("x/B.java"));
        assertFalse(map.containsKey("old.txt"));
        assertTrue(AddedDiffLines.parse(null).isEmpty());
        assertTrue(AddedDiffLines.parse(" ").isEmpty());
        assertEquals("", AddedDiffLines.norm(null));
        assertEquals("a/b", AddedDiffLines.norm("a\\b"));
    }

    private static void writeExitRule(Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/design-rules.yaml"), """
            constraints:
              - id: forbid-exit
                keywords: []
                forbidden_calls: [System.exit]
                required_calls: []
            """);
    }

    private static GateResult evaluateScoped(Path dir, String content, String raw) {
        var diff = new Diff("main", "HEAD",
                List.of(new ChangedFile("src/A.java", ChangedFile.ChangeType.MODIFIED, content)), raw);
        var config = new AIVConfig(List.of(new AIVConfig.GateConfig("design", true, Map.of())), Map.of());
        return new DesignComplianceGate().evaluate(new AIVContext(dir.toAbsolutePath(), diff, config));
    }

    private AIVContext context(Path workspace, List<ChangedFile> files, String rulesPath) {
        var diff = new Diff("main", "HEAD", files, "");
        var config = new AIVConfig(
                List.of(new AIVConfig.GateConfig("design", true, Map.of("rules_path", rulesPath))),
                Map.of()
        );
        return new AIVContext(workspace.toAbsolutePath(), diff, config);
    }

    private AIVContext contextWithExtensions(Path workspace, List<ChangedFile> files, String rulesPath, List<String> extensions) {
        var diff = new Diff("main", "HEAD", files, "");
        var gateConfig = Map.<String, Object>of("rules_path", rulesPath, "file_extensions", extensions);
        var config = new AIVConfig(
                List.of(new AIVConfig.GateConfig("design", true, gateConfig)),
                Map.of()
        );
        return new AIVContext(workspace.toAbsolutePath(), diff, config);
    }
}
