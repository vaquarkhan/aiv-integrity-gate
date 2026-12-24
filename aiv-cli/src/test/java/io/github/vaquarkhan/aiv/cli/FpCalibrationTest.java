/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.report.AuditReport;
import io.github.vaquarkhan.aiv.util.JsonLite;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code aiv fp record --report} binding, duplicate and concurrency safety, and calibration through {@code aiv report}. */
class FpCalibrationTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
    private static final String HEAD = "a".repeat(40);

    private static final Finding DENSITY_A = Finding.atLine("density.x", "a.py", 1, "dense a");
    private static final Finding DENSITY_B = Finding.atLine("density.x", "b.py", 2, "dense b");
    private static final Finding DENSITY_C = Finding.atLine("density.x", "c.py", 3, "dense c");
    private static final Finding TODO_D = new Finding("invariant.placeholder", "d.java", 4, null, 6, null, "placeholder TODO");
    private static final AIVResult RESULT = new AIVResult(false, List.of(
            GateResult.advisory("density", "m", List.of(DENSITY_A, DENSITY_B, DENSITY_C)),
            GateResult.fail("invariant", "m", List.of(TODO_D))), List.of());

    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private final PrintStream originalErr = System.err;

    @AfterEach
    void restore() {
        System.setErr(originalErr);
        EvidenceCommands.CLOCK = Clock.systemUTC();
    }

    private static Map<String, Object> binding(String evidence) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("base_sha", "b".repeat(40));
        b.put("head_sha", HEAD);
        b.put("policy_digest", "sha256:policy");
        b.put("evidence_digest", evidence);
        return b;
    }

    private static Path report(Path dir, String name, String evidence) throws Exception {
        Path report = dir.resolve(name);
        JsonReportWriter.write(RESULT, report, "v", null, binding(evidence));
        return report;
    }

    private static int record(Path report, String id, String verdict, Path out, String... extra) {
        List<String> args = new ArrayList<>(List.of("record", "--report", report.toString(), "--finding-id", id,
                "--verdict", verdict, "--reason", "reviewed by hand", "--reviewer", "alice", "--output", out.toString()));
        args.addAll(List.of(extra));
        return FpCommand.run(args.toArray(String[]::new), CLOCK);
    }

    private void captureErr() {
        err.reset();
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String errText() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void reportCarriesStableFindingIdsAndRunBinding(@TempDir Path dir) throws Exception {
        Object doc = JsonLite.parse(Files.readString(report(dir, "r.json", "sha256:e1")));
        assertEquals(HEAD, JsonLite.get(doc, "head_sha"));
        assertEquals("sha256:policy", JsonLite.get(doc, "policy_digest"));
        assertEquals("sha256:e1", JsonLite.get(doc, "evidence_digest"));
        Object first = JsonLite.list(JsonLite.get(JsonLite.list(JsonLite.get(doc, "gates")).get(0), "findings")).get(0);
        assertEquals(FindingIds.of("density", DENSITY_A), JsonLite.get(first, "finding_id"));
        assertTrue(FindingIds.of("density", DENSITY_A).matches("f-[0-9a-f]{16}"));
        assertEquals(FindingIds.of("density", "density.x", "a.py", 1, null, "dense a"),
                FindingIds.of("density", "density.x", "a.py", 1, null, "dense a"));
        assertEquals(FindingIds.of("g", "r", "src/a.py", 1, null, "m"), FindingIds.of("g", "r", "src\\a.py", 1, null, "m"));
        assertNotEquals(FindingIds.of("g", "r", "a.py", 1, null, "m"), FindingIds.of("g", "r", "a.py", 1, 2L, "m"));
        assertNotEquals(FindingIds.of("g", "r", "a.py", 1, null, "m"), FindingIds.of("h", "r", "a.py", 1, null, "m"));
        assertEquals(FindingIds.of("g", null, null, 1, null, null), FindingIds.of("g", "", "", 1, null, ""));
    }

    @Test
    void runBindingCoversGitAndDiffJsonRuns(@TempDir Path dir) throws Exception {
        Map<String, Object> git = RunBinding.of(dir, "no-such-base", "no-such-head", null, "policy");
        assertNull(git.get("base_sha"), "unresolvable refs bind as null");
        assertNull(git.get("head_sha"));
        assertTrue(String.valueOf(git.get("policy_digest")).startsWith("sha256:"));
        Path diff = dir.resolve("diff.json");
        Files.writeString(diff, "{\"files\":[]}", StandardCharsets.UTF_8);
        Map<String, Object> json = RunBinding.of(dir, "main", "HEAD", diff, "policy");
        assertEquals(git.get("policy_digest"), json.get("policy_digest"));
        assertNotEquals(git.get("evidence_digest"), json.get("evidence_digest"));
        assertNotEquals(json.get("evidence_digest"), RunBinding.of(dir, "main", "HEAD", diff, "other").get("evidence_digest"));
    }

    @Test
    void boundRecordCarriesTheFindingAndItsEvidence(@TempDir Path dir) throws Exception {
        Path report = report(dir, "r.json", "sha256:e1");
        Path out = dir.resolve("fp/false-positives.jsonl");
        String id = FindingIds.of("invariant", TODO_D);
        assertEquals(0, record(report, id, "fp", out));
        Object r = JsonLite.parse(Files.readString(out).trim());
        assertEquals("2", JsonLite.get(r, "schema_version"));
        assertEquals("2026-12-01T10:00:00Z", JsonLite.get(r, "recorded_at"));
        assertEquals("fp", JsonLite.get(r, "verdict"));
        assertEquals(id, JsonLite.get(r, "finding_id"));
        assertEquals("invariant", JsonLite.get(r, "gate_id"));
        assertEquals("invariant.placeholder", JsonLite.get(r, "rule_id"));
        assertEquals("d.java", JsonLite.get(r, "file"));
        assertEquals(4L, JsonLite.get(r, "start_line"));
        assertEquals(6L, JsonLite.get(r, "end_line"));
        assertEquals("placeholder TODO", JsonLite.get(r, "message"));
        assertEquals("sha256:e1", JsonLite.get(r, "evidence_digest"));
        assertEquals("sha256:policy", JsonLite.get(r, "policy_digest"));
        assertEquals(HEAD, JsonLite.get(r, "head_sha"));
        assertTrue(String.valueOf(JsonLite.get(r, "report_sha256")).startsWith("sha256:"));
        assertEquals("reviewed by hand", JsonLite.get(r, "reason"));
        assertEquals("alice", JsonLite.get(r, "reviewer"));

        captureErr();
        assertEquals(1, record(report, id, "tp", out), "same finding of the same evidence is recorded once");
        assertTrue(errText().contains("already recorded") && errText().contains("fp at 2026-12-01T10:00:00Z"), errText());
        assertEquals(1, Files.readAllLines(out).size());
        assertEquals(0, record(report(dir, "r2.json", "sha256:e2"), id, "fp", out), "a new run of the same finding is new evidence");
        assertEquals(2, Files.readAllLines(out).size());
    }

    @Test
    void boundRecordRefusesFindingsTheReportDoesNotProve(@TempDir Path dir) throws Exception {
        Path report = report(dir, "r.json", "sha256:e1");
        Path out = dir.resolve("fp.jsonl");
        String id = FindingIds.of("invariant", TODO_D);
        captureErr();
        assertEquals(1, record(report, "f-0000000000000000", "fp", out));
        assertTrue(errText().contains("is not in"), errText());

        Path edited = dir.resolve("edited.json");
        Files.writeString(edited, Files.readString(report).replace("placeholder TODO", "placeholder XXXX"));
        assertEquals(1, record(edited, id, "fp", out), "stored id no longer matches the edited content");
        assertTrue(errText().contains("the report was edited"), errText());
        Path relabeled = dir.resolve("relabeled.json");
        Files.writeString(relabeled, Files.readString(report).replace(id, "f-1111111111111111"));
        assertEquals(1, record(relabeled, id, "fp", out), "content matches but the stored id was changed");
        assertEquals(1, record(relabeled, "f-1111111111111111", "fp", out));
        assertTrue(Files.notExists(out));
    }

    @Test
    void boundRecordNeedsEvidencePolicyAndHead(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("fp.jsonl");
        Path report = report(dir, "r.json", "sha256:e1");
        String id = FindingIds.of("density", DENSITY_A);
        captureErr();
        assertEquals(2, record(report, id, "fp", out, "--commit", "c".repeat(40)));
        assertTrue(errText().contains("differs from the report head_sha"), errText());
        assertEquals(0, record(report, id, "fp", out, "--commit", HEAD));

        Path legacy = dir.resolve("legacy.json");
        JsonReportWriter.write(RESULT, legacy, "v");
        assertEquals(2, record(legacy, id, "fp", out));
        assertTrue(errText().contains("has no evidence_digest or policy digest"), errText());

        Map<String, Object> finding = new LinkedHashMap<>();
        finding.put("rule_id", "density.x");
        finding.put("file", "a.py");
        finding.put("start_line", 1L);
        finding.put("end_line", 3L);
        finding.put("message", "dense a");
        Map<String, Object> verify = new LinkedHashMap<>();
        verify.put("evidence_digest", "sha256:verify");
        verify.put("policy", Map.of("digest", "sha256:vp"));
        verify.put("gates", List.of(Map.of("id", "density", "findings", List.of(finding))));
        Path verifyReport = dir.resolve("verify.json");
        Files.writeString(verifyReport, JsonLite.write(verify), StandardCharsets.UTF_8);
        String verifyId = FindingIds.of("density", "density.x", "a.py", 1, 3L, "dense a");
        assertEquals(2, record(verifyReport, verifyId, "tp", out));
        assertTrue(errText().contains("has no head_sha; pass --commit"), errText());
        assertEquals(0, record(verifyReport, verifyId, "tp", out, "--commit", "d".repeat(40)));
        List<String> lines = Files.readAllLines(out);
        Object last = JsonLite.parse(lines.get(lines.size() - 1));
        assertEquals("sha256:vp", JsonLite.get(last, "policy_digest"));
        assertEquals("d".repeat(40), JsonLite.get(last, "head_sha"));

        assertEquals(2, record(dir.resolve("missing.json"), id, "fp", out));
        Path notJson = dir.resolve("bad.json");
        Files.writeString(notJson, "{", StandardCharsets.UTF_8);
        assertEquals(2, record(notJson, id, "fp", out));
        assertTrue(errText().contains("cannot read JSON report"), errText());
    }

    @Test
    void boundRecordValidatesArgumentsAndOutput(@TempDir Path dir) throws Exception {
        Path report = report(dir, "r.json", "sha256:e1");
        String id = FindingIds.of("density", DENSITY_A);
        Path out = dir.resolve("fp.jsonl");
        captureErr();
        assertEquals(2, FpCommand.run(new String[] {"record", "--report"}, CLOCK));
        assertEquals(2, FpCommand.run(new String[] {"record", "--report", report.toString(), "--gate", "g"}, CLOCK));
        assertTrue(errText().contains("Unknown option with --report: --gate"), errText());
        assertEquals(2, FpCommand.run(new String[] {"record", "--report", report.toString(), "--report", report.toString()}, CLOCK));
        assertTrue(errText().contains("--report given more than once"), errText());
        assertEquals(2, FpCommand.run(new String[] {"record", "--report", report.toString(), "--finding-id", id,
                "--verdict", "fp"}, CLOCK));
        assertTrue(errText().contains("--reason is required"), errText());
        assertEquals(2, record(report, id, "maybe", out));
        assertTrue(errText().contains("--verdict must be fp or tp"), errText());

        Files.writeString(out, "not json\n", StandardCharsets.UTF_8);
        assertEquals(1, record(report, id, "fp", out), "a corrupt log is not appended to");
        assertTrue(errText().contains("line 1 is not JSON"), errText());
        Path dirOut = dir.resolve("as-dir");
        Files.createDirectory(dirOut);
        assertEquals(1, record(report, id, "fp", dirOut));
        assertTrue(errText().contains("failed to write"), errText());
    }

    @Test
    void concurrentRecordsAppendWholeLinesAndRecordADuplicateOnce(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("fp.jsonl");
        String id = FindingIds.of("density", DENSITY_B);
        Path same = report(dir, "same.json", "sha256:same");
        List<Path> distinct = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            distinct.add(report(dir, "r" + i + ".json", "sha256:e" + i));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> dup = new ArrayList<>();
            List<Future<Integer>> each = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Path r = distinct.get(i);
                dup.add(pool.submit(() -> { start.await(); return record(same, id, "fp", out); }));
                each.add(pool.submit(() -> { start.await(); return record(r, id, "fp", out); }));
            }
            start.countDown();
            int dupOk = 0;
            for (Future<Integer> f : dup) {
                dupOk += f.get() == 0 ? 1 : 0;
            }
            for (Future<Integer> f : each) {
                assertEquals(0, f.get());
            }
            assertEquals(1, dupOk, "exactly one of the concurrent duplicates is recorded");
        } finally {
            pool.shutdownNow();
        }
        List<String> lines = Files.readAllLines(out);
        assertEquals(9, lines.size());
        for (String line : lines) {
            assertEquals(id, JsonLite.get(JsonLite.parse(line), "finding_id"));
        }
    }

    @Test
    void reviewerVerdictsPromoteAndDemoteRulesInTheEvidenceReport(@TempDir Path dir) throws Exception {
        EvidenceCommands.CLOCK = CLOCK;
        Path log = dir.resolve("audit.log");
        EvidenceCommands.record(log, RESULT, dir, "main", "HEAD", 1, false, "v", "workspace", null);
        Path report = report(dir, "aiv-report.json", "sha256:e1");
        Path fp = dir.resolve(".aiv/false-positives.jsonl");
        Path html = dir.resolve("report.html");
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        PrintStream o = new PrintStream(stdout, true, StandardCharsets.UTF_8);
        String[] reportArgs = {"--audit-log", log.toString(), "--out", html.toString(),
                "--false-positive-log", fp.toString(), "--min-labeled", "2"};

        assertEquals(0, record(report, FindingIds.of("density", DENSITY_A), "tp", fp));
        assertEquals("needs labels (1/2)", verdict(log, fp, "density.x"));
        assertEquals(0, record(report, FindingIds.of("density", DENSITY_B), "tp", fp));
        assertEquals("ready to promote", verdict(log, fp, "density.x"));
        assertEquals(0, EvidenceCommands.report(reportArgs, o, System.err));
        assertTrue(stdout.toString(StandardCharsets.UTF_8).contains("reviewer verdicts: 2 from "), stdout.toString());
        assertTrue(Files.readString(html).contains("ready to promote"));

        assertEquals(0, record(report, FindingIds.of("density", DENSITY_C), "fp", fp));
        assertEquals("keep advisory", verdict(log, fp, "density.x"), "one false positive demotes the rule");
        assertEquals("needs labels (0/2)", verdict(log, fp, "invariant.placeholder"));
        assertEquals(0, record(report, FindingIds.of("invariant", TODO_D), "fp", fp));
        assertEquals("review: false positives on a blocking rule", verdict(log, fp, "invariant.placeholder"));
        assertEquals(0, EvidenceCommands.report(reportArgs, o, System.err));
        String page = Files.readString(html);
        assertTrue(page.contains("keep advisory") && page.contains("review: false positives on a blocking rule"), page);

        Files.writeString(fp, "{\"schema_version\":\"9\"}\n", StandardCharsets.UTF_8);
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        assertEquals(2, EvidenceCommands.report(reportArgs, o, new PrintStream(e, true, StandardCharsets.UTF_8)));
        assertTrue(e.toString(StandardCharsets.UTF_8).contains("schema_version must be"), e.toString());
    }

    private static String verdict(Path log, Path fp, String rule) throws Exception {
        return AuditReport.load(log, null, AuditReport.readFalsePositiveLog(fp)).rules().get(rule).verdict(2);
    }
}
