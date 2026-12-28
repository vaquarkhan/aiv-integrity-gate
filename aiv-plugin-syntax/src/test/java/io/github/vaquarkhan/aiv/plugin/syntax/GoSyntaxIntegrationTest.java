/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.plugin.syntax;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Runs the installed gofmt so a fallback to individual files cannot hide a broken batch command. */
class GoSyntaxIntegrationTest {

    private final List<List<String>> commands = new ArrayList<>();
    private final ProcessCommandExecutor process = new ProcessCommandExecutor();
    private GoSyntaxValidator validator;

    @BeforeEach
    void requireGofmt() throws Exception {
        CommandExecutor.ExecResult probe = process.run(List.of("gofmt", "-h"), "");
        if ("true".equals(System.getenv("GITHUB_ACTIONS")) && "Linux".equals(System.getenv("RUNNER_OS"))) {
            assertTrue(probe.available(), "Linux CI must provide gofmt for the real batch integration test");
        }
        assumeTrue(probe.available(), "gofmt is not installed");
        validator = new GoSyntaxValidator((command, stdin) -> {
            commands.add(List.copyOf(command));
            return process.run(command, stdin);
        }, "gofmt");
    }

    @Test
    void realGofmtChecksValidFilesInOneDirectoryBatch() {
        List<ValidationResult> results = validator.validateAll(List.of(
                "package main\n\nfunc main() {}\n",
                "package main\nfunc unformatted( ) {}\n",
                "package other\n"));

        assertEquals(1, commands.size(), "valid files must be checked by one gofmt process");
        assertEquals(List.of("gofmt", "-l", "-e"), commands.get(0).subList(0, 3));
        assertFalse(Files.exists(Path.of(commands.get(0).get(3))), "temporary batch directory is removed");
        assertEquals(3, results.size());
        for (ValidationResult result : results) {
            assertTrue(result.valid(), result.detail());
            assertFalse(result.skipped(), result.detail());
        }
    }

    @Test
    void realGofmtAttributesSyntaxErrorsWithoutFallingBack() {
        List<ValidationResult> results = validator.validateAll(List.of(
                "package main\n",
                "package main\nfunc broken( {\n",
                "package other\n",
                "package broken\nvar x = )\n"));

        assertEquals(1, commands.size(), "syntax errors must be reported by the same batch process");
        assertEquals(4, results.size());
        assertTrue(results.get(0).valid());
        assertTrue(results.get(2).valid());
        for (int index : List.of(1, 3)) {
            assertFalse(results.get(index).valid(), results.get(index).detail());
            assertFalse(results.get(index).skipped(), results.get(index).detail());
            assertEquals(2, results.get(index).line());
        }
    }

    @Test
    void realGofmtSplitsMoreThanTwoHundredFilesIntoBatches() {
        List<String> sources = new ArrayList<>();
        for (int i = 0; i < BatchFiles.BATCH_SIZE + 2; i++) {
            sources.add("package main\n");
        }
        sources.set(BatchFiles.BATCH_SIZE + 1, "package main\nfunc {\n");

        List<ValidationResult> results = validator.validateAll(sources);

        assertEquals(2, commands.size());
        assertEquals(sources.size(), results.size());
        for (int i = 0; i < results.size() - 1; i++) {
            assertTrue(results.get(i).valid(), results.get(i).detail());
            assertFalse(results.get(i).skipped());
        }
        assertFalse(results.get(results.size() - 1).valid());
    }
}
