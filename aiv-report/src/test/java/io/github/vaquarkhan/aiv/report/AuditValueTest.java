/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.report;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditValueTest {

    @Test
    void countsBlocksFixesAndLabelledPrecision(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("a.log");
        Finding hard = Finding.atLine("invariant.placeholder", "A.java", 1, "TODO");
        Finding soft = Finding.atLine("duplication.clone", "B.java", 2, "clone");
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(false, List.of(GateResult.fail("invariant", "x", List.of(hard)))),
                Map.of("head_sha", "aaa")));
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(true, List.of(GateResult.advisory("duplication", "y", List.of(soft)))),
                Map.of("head_sha", "bbb")));
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(true, List.of(GateResult.pass("invariant"))),
                Map.of("head_sha", "aaa")));
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(false, List.of(GateResult.fail("invariant", "x", List.of(hard)))),
                Map.of("head_sha", "HEAD")));
        Path labels = dir.resolve("l.csv");
        Files.writeString(labels, "invariant.placeholder,A.java,1,tp\nduplication.clone,B.java,2,fp\n",
                StandardCharsets.UTF_8);
        AuditReport report = AuditReport.load(log, null, AuditReport.readLabels(labels));
        AuditReport.Value value = report.value(null);
        assertEquals(2, value.blockedRuns());
        assertEquals(1, value.advisoryOnlyRuns());
        assertEquals(1, value.fixedAfterBlock());
        assertEquals(2, value.confirmed());
        assertEquals(1, value.falseAlarms());
        assertEquals(2.0 / 3.0, value.precision(), 0.0001);
        assertEquals(2, value.blocksPerGate().get("invariant"));
        assertNull(value.minutesSaved());
        String line = report.valueLine(null);
        assertTrue(line.startsWith("value: blocked 2"), line);
        assertTrue(!line.contains("minutes saved"), line);
        assertTrue(report.html(1).contains("Value over this period"));
        assertTrue(!report.html(1).contains("Estimated review minutes saved"));
    }

    @Test
    void minutesSavedUseTheCallerFigure(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("a.log");
        Finding hard = Finding.atLine("syntax.parse", "A.java", 1, "bad");
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(false, List.of(GateResult.fail("syntax", "x", List.of(hard)))),
                Map.of("head_ref", "ccc")));
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(true, List.of(GateResult.pass("syntax"))),
                Map.of("head_ref", "ccc")));
        AuditReport report = AuditReport.load(log, null, List.of());
        assertEquals(20, report.value(20).minutesSaved());
        assertTrue(report.valueLine(20).contains("minutes saved 20"));
        assertTrue(report.html(1, 20).contains("Estimated review minutes saved"));
        assertEquals(0.0, report.value(20).precision());
        AuditRecords.append(log, AuditRecords.gateRun(
                new AIVResult(true, List.of()), Map.of("head_sha", "")));
        AuditReport blank = AuditReport.load(log, null, List.of());
        assertEquals(1, blank.value(5).fixedAfterBlock());
    }
}
