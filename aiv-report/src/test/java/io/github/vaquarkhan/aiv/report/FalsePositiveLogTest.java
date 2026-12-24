/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FalsePositiveLogTest {

    @Test
    void readsBoundAndLegacyRecordsAsLabels(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("fp.jsonl");
        Files.writeString(log, String.join("\n",
                "{\"schema_version\":\"2\",\"verdict\":\"tp\",\"rule_id\":\"density.x\",\"file\":\"src\\\\a.py\",\"start_line\":3}",
                "",
                "{\"schema_version\":\"2\",\"verdict\":\"fp\",\"rule_id\":\"density.x\",\"file\":\"b.py\",\"start_line\":4}",
                "{\"schema_version\":\"1\",\"rule_id\":\"invariant.todo\",\"file\":\"c.java\",\"line\":7,\"reason\":\"r\"}",
                ""), StandardCharsets.UTF_8);
        List<AuditReport.Label> labels = AuditReport.readFalsePositiveLog(log);
        assertEquals(List.of(
                new AuditReport.Label("density.x", "src/a.py", 3, true),
                new AuditReport.Label("density.x", "b.py", 4, false),
                new AuditReport.Label("invariant.todo", "c.java", 7, false)), labels);
    }

    @Test
    void rejectsLinesThatAreNotRecords(@TempDir Path dir) throws Exception {
        assertRejected(dir, "not json", "line 1: not JSON");
        assertRejected(dir, "{\"schema_version\":\"3\",\"verdict\":\"fp\"}", "schema_version must be");
        assertRejected(dir, "{\"verdict\":\"fp\"}", "schema_version must be");
        assertRejected(dir, "{\"schema_version\":\"2\",\"verdict\":\"maybe\",\"rule_id\":\"r\",\"file\":\"f\",\"start_line\":1}",
                "verdict must be fp or tp");
        assertRejected(dir, "{\"schema_version\":\"2\",\"verdict\":\"fp\",\"file\":\"f\",\"start_line\":1}", "are required");
        assertRejected(dir, "{\"schema_version\":\"2\",\"verdict\":\"fp\",\"rule_id\":\"r\",\"start_line\":1}", "are required");
        assertRejected(dir, "{\"schema_version\":\"1\",\"rule_id\":\"r\",\"file\":\"f\",\"line\":\"7\"}", "are required");
    }

    private static void assertRejected(Path dir, String line, String expected) throws Exception {
        Path log = dir.resolve("bad.jsonl");
        Files.writeString(log, line + "\n", StandardCharsets.UTF_8);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> AuditReport.readFalsePositiveLog(log));
        assertTrue(e.getMessage().startsWith("bad.jsonl line 1: ") && e.getMessage().contains(expected), e.getMessage());
    }
}
