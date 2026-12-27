/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyntaxPrecisionTest {

    private static AIVContext ctx(ChangedFile... files) {
        return new AIVContext(Paths.get("."), new Diff("base", "head", List.of(files), ""),
                new AIVConfig(List.of(), Map.of()));
    }

    private static SyntaxGate gate() {
        return new SyntaxGate(src -> ValidationResult.ok(),
                src -> src.contains("NOT_JS") ? ValidationResult.fail(1, "bad js") : ValidationResult.ok(),
                src -> ValidationResult.ok(),
                src -> ValidationResult.ok());
    }

    @Test
    void permitsAsIdentifierParses() {
        assertTrue(SyntaxGate.validateJava("class A { int permits; }").valid());
    }

    @Test
    void java21RecordAndSwitchPatternsParse() {
        String src = """
                class A {
                  record Point(int x, int y) {}
                  int m(Object o) {
                    if (o instanceof Point(int x, int y)) {
                      return switch (o) {
                        case String s when s.isEmpty() -> 1;
                        default -> x + y;
                      };
                    }
                    return 0;
                  }
                }
                """;
        assertTrue(SyntaxGate.validateJava(src).valid(), SyntaxGate.validateJava(src).detail());
    }

    @Test
    void brokenJavaStillFails() {
        assertFalse(SyntaxGate.validateJava("class A { int x = ; }").valid());
    }

    @Test
    void jsxInJsIsUnverified() {
        CommandExecutor exec = (cmd, stdin) -> new CommandExecutor.ExecResult(1, "SyntaxError: Unexpected token", true);
        var v = new NodeSyntaxValidator(exec, "node", false, false);
        var r = v.validate("function App() { return <div>hi</div>; }\n");
        assertTrue(r.skipped(), r.detail());
    }

    @Test
    void importDeferIsUnverified() {
        CommandExecutor exec = (cmd, stdin) -> new CommandExecutor.ExecResult(1, "SyntaxError: Unexpected identifier", true);
        var v = new NodeSyntaxValidator(exec, "node", false, false);
        assertTrue(v.validate("import defer * as ns from './m.js';\n").skipped());
        assertTrue(v.validate("import source mod from './m.wasm';\n").skipped());
        assertTrue(v.validate("const p = import.defer('./m.js');\n").skipped());
    }

    @Test
    void v8IntrinsicsAreUnverified() {
        CommandExecutor exec = (cmd, stdin) -> new CommandExecutor.ExecResult(1, "SyntaxError: Unexpected token %", true);
        var v = new NodeSyntaxValidator(exec, "node", false, false);
        assertTrue(v.validate("%PrepareFunctionForOptimization(f);\n").skipped());
    }

    @Test
    void htmlInsideStringsIsNotJsx() {
        CommandExecutor exec = (cmd, stdin) -> new CommandExecutor.ExecResult(1, "SyntaxError: missing )", true);
        var v = new NodeSyntaxValidator(exec, "node", false, false);
        var r = v.validate("const html = `<span>${x}</span>`;\nconst y = ;\n");
        assertFalse(r.valid());
        assertFalse(r.skipped());
    }

    @Test
    void maskKeepsCodeAndLineBreaks() {
        String masked = NodeSyntaxValidator.maskStringsAndComments(
                "const x = '<div>';\n// <span>\n/* <p> */\nreturn <b>;\n");
        assertTrue(masked.contains("return <b>;"));
        assertFalse(masked.contains("<div>"));
        assertFalse(masked.contains("<span>"));
        assertEquals(4, masked.chars().filter(c -> c == '\n').count());
        assertEquals("", NodeSyntaxValidator.maskStringsAndComments(null));
        assertEquals("", NodeSyntaxValidator.maskStringsAndComments(""));
        String escaped = NodeSyntaxValidator.maskStringsAndComments("const s = \"a\\\"<div>\";\n");
        assertFalse(escaped.contains("<div>"));
        assertTrue(escaped.contains("const s = "));
    }

    @Test
    void plainBrokenJsStillFails() {
        CommandExecutor exec = (cmd, stdin) -> new CommandExecutor.ExecResult(1, "SyntaxError: Unexpected token", true);
        var v = new NodeSyntaxValidator(exec, "node", false, false);
        var r = v.validate("const x = ;\n");
        assertFalse(r.valid());
        assertFalse(r.skipped());
    }

    @Test
    void brokenFixtureIsUnverifiedNotBlocked() {
        GateResult r = gate().evaluate(ctx(new ChangedFile(
                "test/fixtures/syntax/bad_syntax_esm_ambiguous.js", ChangedFile.ChangeType.ADDED, "NOT_JS\n")));
        assertTrue(r.isPassed(), r.getMessage());
        assertEquals("syntax.unverified", r.getFindings().get(0).getRuleId());
    }

    @Test
    void brokenSourceOutsideFixturesStillBlocks() {
        GateResult r = gate().evaluate(ctx(new ChangedFile(
                "lib/internal/fixtures.js", ChangedFile.ChangeType.ADDED, "NOT_JS\n")));
        assertFalse(r.isPassed());
        assertEquals("syntax.parse", r.getFindings().get(0).getRuleId());
    }

    @Test
    void fixturePathDetection() {
        assertTrue(SyntaxGate.isFixturePath("test/fixtures/a.js"));
        assertTrue(SyntaxGate.isFixturePath("__fixtures__/a.js"));
        assertTrue(SyntaxGate.isFixturePath("pkg/test-data/a.js"));
        assertTrue(SyntaxGate.isFixturePath("pkg/test_data/a.js"));
        assertTrue(SyntaxGate.isFixturePath("__snapshots__/a.js"));
        assertTrue(SyntaxGate.isFixturePath("golden/a.js"));
        assertTrue(SyntaxGate.isFixturePath("testcases/a.js"));
        assertFalse(SyntaxGate.isFixturePath("lib/internal/fixtures.js"));
        assertTrue(SyntaxGate.isVendoredPath("deps/v8/test.js"));
        assertTrue(SyntaxGate.isVendoredPath("third_party/lib/a.js"));
        assertTrue(SyntaxGate.isVendoredPath("third-party/lib/a.js"));
        assertTrue(SyntaxGate.isVendoredPath("vendor/lib/a.js"));
        assertFalse(SyntaxGate.isVendoredPath("src/deps/a.js"));
        GateResult vendored = gate().evaluate(ctx(new ChangedFile(
                "deps/v8/test/mjsunit/bad.js", ChangedFile.ChangeType.ADDED, "NOT_JS\n")));
        assertTrue(vendored.isPassed(), vendored.getMessage());
        assertEquals("syntax.unverified", vendored.getFindings().get(0).getRuleId());
    }
}
