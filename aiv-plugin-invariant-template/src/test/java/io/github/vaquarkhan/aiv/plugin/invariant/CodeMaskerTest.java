/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.invariant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodeMaskerTest {

    private static String sp(int n) {
        return " ".repeat(n);
    }

    @Test
    void blanksStringContentsAndKeepsQuotesAndLength() {
        String src = "test(\"assert true\") { x }";
        String masked = CodeMasker.mask("FooSuite.scala", src);
        assertEquals("test(\"" + sp(11) + "\") { x }", masked);
        assertEquals(src.length(), masked.length());
    }

    @Test
    void blanksLineAndBlockCommentsOutsidePython() {
        String src = "a // assertTrue(true)\nb /* assertTrue(true)\n */ c";
        String masked = CodeMasker.mask("FooTest.java", src);
        assertEquals("a " + sp(19) + "\nb " + sp(19) + "\n" + sp(3) + " c", masked);
    }

    @Test
    void pythonUsesHashCommentsAndTripleQuotesOfBothKinds() {
        String src = "x = 1  # assert True\ns = '''assert True'''\nd = \"\"\"assert True\"\"\"\nassert True\n";
        String masked = CodeMasker.mask("tests/test_x.py", src);
        assertEquals("x = 1  " + sp(13) + "\ns = '''" + sp(11) + "'''\nd = \"\"\"" + sp(11) + "\"\"\"\nassert True\n",
                masked);
    }

    @Test
    void hashIsCodeOutsidePythonAndSlashIsCodeInPython() {
        assertEquals("#x", CodeMasker.mask("a.js", "#x"));
        assertEquals("a // b", CodeMasker.mask("a.py", "a // b"));
    }

    @Test
    void escapedQuotesStayInsideTheString() {
        assertEquals("\"" + sp(11) + "\" + y", CodeMasker.mask("a.js", "\"a \\\" assert\" + y"));
    }

    @Test
    void singleAndDoubleQuotedStringsStopAtEndOfLine() {
        // A Scala symbol or Rust lifetime opens a quote that never closes; the next line is still code.
        assertEquals("val s = '   \nassertTrue(true)\n",
                CodeMasker.mask("A.scala", "val s = 'sym\nassertTrue(true)\n"));
    }

    @Test
    void backslashBeforeNewlineDoesNotSwallowTheLineBreak() {
        assertEquals("\"  \nnext", CodeMasker.mask("a.js", "\"a\\\nnext"));
    }

    @Test
    void backtickTemplatesMaySpanLines() {
        String body = "expect(true).toBe(true)";
        String masked = CodeMasker.mask("a.test.js", "const t = `x\n" + body + "`;\ncode");
        assertEquals("const t = ` \n" + sp(body.length()) + "`;\ncode", masked);
    }

    @Test
    void javaTextBlockIsMasked() {
        String masked = CodeMasker.mask("FooTest.java", "String b = \"\"\"\n    assertTrue(true)\n    \"\"\";");
        assertEquals("String b = \"\"\"\n" + sp(20) + "\n" + sp(4) + "\"\"\";", masked);
    }

    @Test
    void escapedTripleQuoteDoesNotCloseAJavaTextBlock() {
        String masked = CodeMasker.mask("FooTest.java", "String b = \"\"\"\n  a \\\"\"\" assertTrue(true)\n  \"\"\";");
        assertEquals("String b = \"\"\"\n" + sp(25) + "\n" + sp(2) + "\"\"\";", masked);
    }

    @Test
    void scalaAndKotlinTripleQuotedStringsAreRaw() {
        assertEquals("val s = \"\"\"" + sp(2) + "\"\"\" assertTrue(true)",
                CodeMasker.mask("ASuite.scala", "val s = \"\"\"a\\\"\"\" assertTrue(true)"));
        assertEquals("val s = \"\"\"" + sp(2) + "\"\"\" x",
                CodeMasker.mask("A.kt", "val s = \"\"\"a\\\"\"\" x"));
    }

    @Test
    void unterminatedLiteralsAndCommentsBlankToTheEnd() {
        assertEquals(sp(8), CodeMasker.mask("a.java", "/* open "));
        assertEquals("\"\"\"" + sp(5), CodeMasker.mask("a.java", "\"\"\"open "));
        assertEquals("\"" + sp(5), CodeMasker.mask("a.java", "\"open "));
        assertEquals("`  \n  ", CodeMasker.mask("a.js", "`ab\ncd"));
        assertEquals("a " + sp(6), CodeMasker.mask("a.py", "a # open"));
        assertEquals("x", CodeMasker.mask(null, "x"));
    }

    @Test
    void preservesCarriageReturnsInBlankedRegions() {
        assertEquals(sp(4) + "\r\n" + sp(4), CodeMasker.mask("a.java", "/* a\r\nb */"));
    }

    @Test
    void placeholderPatternIsCaseSensitive() {
        assertTrue(InvariantGate.PLACEHOLDER_TEST.matcher("assert True").find());
        assertTrue(InvariantGate.PLACEHOLDER_TEST.matcher("self.assertTrue(True)").find());
        assertTrue(InvariantGate.PLACEHOLDER_TEST.matcher("assertEquals(true, true)").find());
        assertFalse(InvariantGate.PLACEHOLDER_TEST.matcher("assert true").find());
        assertFalse(InvariantGate.PLACEHOLDER_TEST.matcher("myassert True").find());
    }
}
