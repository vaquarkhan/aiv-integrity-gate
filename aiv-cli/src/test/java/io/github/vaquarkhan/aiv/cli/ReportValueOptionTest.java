/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.report.AuditRecords;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportValueOptionTest {

    @Test
    void reportPrintsValueLineAndHonorsMinutes(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("a.log");
        Finding hard = Finding.atLine("invariant.placeholder", "A.java", 1, "TODO");
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(false, List.of(GateResult.fail("invariant", "x", List.of(hard)))),
                Map.of("head_sha", "abc")));
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(true, List.of(GateResult.pass("invariant"))),
                Map.of("head_sha", "abc")));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Path html = dir.resolve("r.html");
        assertEquals(0, EvidenceCommands.report(new String[] {
                "--audit-log", log.toString(), "--out", html.toString(), "--minutes-per-round", "15"
        }, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8)));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("value: blocked 1"), text);
        assertTrue(text.contains("minutes saved 15"), text);
        assertTrue(Files.readString(html).contains("Value over this period"));
        assertEquals(2, EvidenceCommands.report(new String[] {
                "--audit-log", log.toString(), "--minutes-per-round", "-1"
        }, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8)));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("--minutes-per-round must be >= 0"));
        assertEquals(2, EvidenceCommands.report(new String[] {
                "--audit-log", log.toString(), "--minutes-per-round", "x"
        }, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8)));
    }
}
