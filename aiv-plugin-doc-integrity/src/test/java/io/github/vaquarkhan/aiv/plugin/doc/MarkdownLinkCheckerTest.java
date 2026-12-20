/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.doc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MarkdownLinkCheckerTest {

    @Test
    void slugifyHeadingMatchesGitHubStyle() {
        assertEquals("running-individual-tests", MarkdownLinkChecker.slugifyHeading("Running Individual Tests"));
        assertEquals("foo", MarkdownLinkChecker.slugifyHeading("FOO!!!"));
        assertEquals("a", MarkdownLinkChecker.slugifyHeading("---a"));
        assertEquals("b", MarkdownLinkChecker.slugifyHeading("b---"));
    }

    @Test
    void passesWhenRelativeTargetExists(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/target.md"), "# Hi\n");
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("README.md", "See [t](docs/target.md)"));
    }

    @Test
    void failsWhenTargetMissing(@TempDir Path root) throws Exception {
        var checker = new MarkdownLinkChecker(root);
        String v = checker.validate("README.md", "See [t](docs/nope.md)");
        assertNotNull(v);
        assertTrue(v.contains("does not exist"));
    }

    @Test
    void skipsLinkTargetsThatAreNotValidPaths(@TempDir Path root) {
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("README.md", "See [t](docs/a\u0000b.md)"));
    }

    @Test
    void skipsExternalHttp(@TempDir Path root) {
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("README.md", "[a](https://example.com/x)"));
    }

    @Test
    void anchorPassesWhenHeadingPresent(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/other.md"), "## Running Individual Tests\n\nbody\n");
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("AGENTS.md", "See [x](docs/other.md#running-individual-tests)"));
    }

    @Test
    void anchorFailsWhenHeadingMissing(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/other.md"), "## Something Else\n");
        var checker = new MarkdownLinkChecker(root);
        String v = checker.validate("README.md", "See [x](docs/other.md#running-individual-tests)");
        assertNotNull(v);
        assertTrue(v.contains("fragment"));
    }

    @Test
    void returnsNullForNullOrEmptyContent(@TempDir Path root) {
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("README.md", null));
        assertNull(checker.validate("README.md", ""));
    }

    @Test
    void skipsFragmentOnlyAndEmptyTargets(@TempDir Path root) {
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("a.md", "[x](#only-fragment)"));
        assertNull(checker.validate("a.md", "[x]()"));
        assertNull(checker.validate("a.md", "[x](   )"));
    }

    @Test
    void stripsOptionalLinkTitle(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("d"));
        Files.writeString(root.resolve("d/t.md"), "# OK\n");
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("z.md", "[l](d/t.md \"title\")"));
    }

    @Test
    void skipsMailtoFtpAndProtocolRelative(@TempDir Path root) {
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("a.md", "[m](mailto:a@b)"));
        assertNull(checker.validate("a.md", "[f](ftp://h/x)"));
        assertNull(checker.validate("a.md", "[c](//example/x)"));
    }

    @Test
    void failsWhenLinkEscapesWorkspace(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("sub"));
        Files.writeString(root.resolve("sub/page.md"), "x");
        var checker = new MarkdownLinkChecker(root);
        String v = checker.validate("sub/page.md", "[o](../../outside.md)");
        assertNotNull(v);
        assertTrue(v.contains("escapes workspace"));
    }

    @Test
    void resolvesWindowsStyleSeparatorsInRelativeTarget(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("docs/nested.md"), "# N\n");
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("README.md", "[n](docs\\\\nested.md)"));
    }

    @Test
    void anchorCheckReportsErrorWhenTargetIsNotUtf8(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("d"));
        Path md = root.resolve("d/x.md");
        Files.write(md, new byte[]{(byte) 0x80, (byte) 0xFF});
        var checker = new MarkdownLinkChecker(root);
        String v = checker.validate("README.md", "[l](d/x.md#any)");
        assertNotNull(v);
        assertTrue(v.contains("could not read"));
    }

    @Test
    void skipsWhenPathPartEmptyAfterFragmentSplit(@TempDir Path root) {
        var checker = new MarkdownLinkChecker(root);
        assertNull(checker.validate("README.md", "[l]( #only-fragment)"));
    }
}
