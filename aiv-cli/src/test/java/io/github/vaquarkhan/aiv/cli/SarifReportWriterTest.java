/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SarifReportWriterTest {

    @Test
    void writesEmptyResultsWhenAllGatesPass(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("pass.sarif");
        SarifReportWriter.write(new AIVResult(true, List.of(GateResult.pass("density"))), out, "1.0");
        String s = Files.readString(out);
        assertTrue(s.contains("\"results\": []"));
        assertTrue(s.contains("\"doctorMode\": false"));
    }

    @Test
    void writesDoctorModeInRunProperties(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("doctor.sarif");
        SarifReportWriter.write(new AIVResult(true, List.of(GateResult.pass("density")),
                List.of("[DOCTOR] Informational")), out, "1.0");
        assertTrue(Files.readString(out).contains("\"doctorMode\": true"));
    }

    @Test
    void writesGateLevelResultWhenGateHasNoFindings(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("gate-only.sarif");
        var result = new AIVResult(false, List.of(GateResult.fail("design", "forbidden")));
        SarifReportWriter.write(result, out, "1.0");
        String s = Files.readString(out);
        assertTrue(s.contains("design.gate"));
        assertTrue(s.contains("forbidden"));
    }

    @Test
    void writesCommaBetweenMultipleResults(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("multi.sarif");
        var f1 = Finding.atLine("a", "x.java", 1, "m1");
        var f2 = Finding.atLine("b", "y.java", 2, "m2");
        var result = new AIVResult(false, List.of(GateResult.fail("g", "x", List.of(f1, f2))));
        SarifReportWriter.write(result, out, "1.0");
        String s = Files.readString(out);
        assertTrue(s.contains("\"ruleId\": \"a\""));
        assertTrue(s.contains("\"ruleId\": \"b\""));
    }

    @Test
    void writesPassWithUnverifiedFindingAsNote(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("unverified.sarif");
        Finding finding = Finding.atLine("syntax.unverified", "a.tsx", 1, "transform unavailable");
        GateResult unverified = new GateResult("syntax", true, "SKIPPED", false, List.of(finding));
        SarifReportWriter.write(new AIVResult(true, List.of(unverified)), out, "1.0");
        String sarif = Files.readString(out);
        assertTrue(sarif.contains("syntax.unverified"));
        assertTrue(sarif.contains("\"level\": \"note\""));
        assertTrue(sarif.contains("\"fullyChecked\": false"), sarif);
        assertTrue(sarif.contains("\"notCheckedCount\": 1"), sarif);
        assertTrue(sarif.contains("\"notCheckedSummary\": \"1 file unverified (syntax)\""), sarif);
    }

    @Test
    void cleanRunIsFullyCheckedInRunProperties(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("clean.sarif");
        SarifReportWriter.write(new AIVResult(true, List.of(GateResult.pass("density"))), out, "1.0");
        String sarif = Files.readString(out);
        assertTrue(sarif.contains("\"fullyChecked\": true"), sarif);
        assertTrue(sarif.contains("\"notCheckedCount\": 0"), sarif);
        assertTrue(sarif.contains("\"notCheckedSummary\": \"\""), sarif);
    }

    @Test
    void preservesBlockingAndAdvisorySeverity(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("severity.sarif");
        var result = new AIVResult(false, List.of(
                GateResult.fail("hard", "blocked"),
                GateResult.advisory("soft", "review")));
        SarifReportWriter.write(result, out, "1.0");
        String s = Files.readString(out);
        assertTrue(s.contains("\"ruleId\": \"hard.gate\""));
        assertTrue(s.contains("\"level\": \"error\""));
        assertTrue(s.contains("\"ruleId\": \"soft.gate\""));
        assertTrue(s.contains("\"level\": \"warning\""));
    }

    @Test
    void writesSarifVersionAndResult(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("out.sarif");
        var f = Finding.atLine("density.entropy", "a/B.java", 4, "low entropy");
        var result = new AIVResult(false, List.of(GateResult.fail("density", "x", List.of(f))));
        SarifReportWriter.write(result, out, "9.9.9");
        String s = Files.readString(out);
        assertTrue(s.contains("\"version\": \"2.1.0\""));
        assertTrue(s.contains("density.entropy"));
        assertTrue(s.contains("a/B.java"));
        assertTrue(s.contains("\"startLine\": 4"));
    }
}
