/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FpCommandTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void recordAppendsStructuredJsonl(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("nested").resolve("fps.jsonl");
        int rc1 = FpCommand.run(new String[] {
                "record",
                "--gate", "density",
                "--rule", "placeholder-comment",
                "--file", "src/Foo.java",
                "--line", "42",
                "--reason", "intentional \"stub\" \\ line\nnext\r\t\u0007",
                "--commit", "abc1234",
                "--reviewer", "alice",
                "--output", out.toString()
        }, FIXED_CLOCK);
        assertEquals(0, rc1);

        int rc2 = Main.run(new String[] {
                "fp", "record",
                "--gate", "doc-integrity",
                "--rule", "doc-link",
                "--file", "README.md",
                "--line", "7",
                "--reason", "valid relative anchor",
                "--output", out.toString()
        });
        assertEquals(0, rc2);

        List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("\"schema_version\":\"1\""));
        assertTrue(lines.get(0).contains("\"recorded_at\":\"2026-12-23T12:00:00Z\""));
        assertTrue(lines.get(0).contains("\"gate_id\":\"density\""));
        assertTrue(lines.get(0).contains("\"rule_id\":\"placeholder-comment\""));
        assertTrue(lines.get(0).contains("\"file\":\"src/Foo.java\""));
        assertTrue(lines.get(0).contains("\"line\":42"));
        assertTrue(lines.get(0).contains("\\\"stub\\\" \\\\ line\\nnext\\r\\t\\u0007"));
        assertTrue(lines.get(0).contains("\"commit_sha\":\"abc1234\""));
        assertTrue(lines.get(0).contains("\"reviewer\":\"alice\""));
        assertTrue(lines.get(1).contains("\"gate_id\":\"doc-integrity\""));
    }

    @Test
    void helpAndUnknownSubcommand() {
        assertEquals(0, FpCommand.run(new String[0], FIXED_CLOCK));
        assertEquals(0, FpCommand.run(new String[] {"--help"}, FIXED_CLOCK));
        assertEquals(0, FpCommand.run(new String[] {"-h"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"unknown"}, FIXED_CLOCK));
    }

    @Test
    void validationErrorsReturnExitCode2() {
        assertEquals(2, FpCommand.run(new String[] {"record", "--gate"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--bogus", "x"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--rule", "r", "--file", "f", "--line", "1", "--reason", "x"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--gate", "g", "--file", "f", "--line", "1", "--reason", "x"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--gate", "g", "--rule", "r", "--line", "1", "--reason", "x"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--gate", "g", "--rule", "r", "--file", "f", "--line", "1"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--gate", "g", "--rule", "r", "--file", "f", "--line", "abc", "--reason", "x"}, FIXED_CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--gate", "g", "--rule", "r", "--file", "f", "--line", "0", "--reason", "x"}, FIXED_CLOCK));
    }

    @Test
    void ioErrorReturnsExitCode1(@TempDir Path tmp) {
        int rc = FpCommand.run(new String[] {
                "record",
                "--gate", "density",
                "--rule", "r",
                "--file", "a.java",
                "--line", "1",
                "--reason", "not a bug",
                "--output", tmp.toString()
        }, FIXED_CLOCK);
        assertEquals(1, rc);
    }

    @Test
    void writesToCurrentDirWithoutParent(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("plain.jsonl");
        int rc = FpCommand.run(new String[] {
                "record",
                "--gate", "density",
                "--rule", "r",
                "--file", "a.java",
                "--line", "1",
                "--reason", "ok",
                "--output", out.getFileName().toString()
        }, FIXED_CLOCK);
        try {
            assertEquals(0, rc);
        } finally {
            Files.deleteIfExists(Path.of(out.getFileName().toString()));
        }
    }
}
