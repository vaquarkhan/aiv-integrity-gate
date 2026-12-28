/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.NotChecked;
import io.github.vaquarkhan.aiv.model.ReviewDisposition;
import io.github.vaquarkhan.aiv.port.QualityGate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * prometheus/prometheus#19024 never returned a verdict: a run now has a time budget and names what it skipped.
 * apache/arrow#50731 needed a hand-set flag: duplicate and queue facts now come from one JSON file.
 */
class RunBudgetAndPrFactsTest {

    private static final AIVConfig EMPTY = new AIVConfig(List.of(), Map.of());
    private static final Function<String, String> NO_ENV = key -> null;

    private static AIVContext ctx(int files) {
        List<ChangedFile> changed = new ArrayList<>();
        for (int i = 0; i < files; i++) {
            changed.add(new ChangedFile("src/f" + i + ".java", ChangedFile.ChangeType.MODIFIED, "class X{}"));
        }
        return new AIVContext(Path.of("."), new Diff("b", "h", changed, ""), EMPTY);
    }

    private static QualityGate gate(String id, Function<AIVContext, GateResult> body) {
        return new QualityGate() {
            @Override
            public String getId() {
                return id;
            }

            @Override
            public GateResult evaluate(AIVContext context) {
                return body.apply(context);
            }
        };
    }

    // ---- run budget ----

    @Test
    void runOptionParsersRejectMalformedValues() {
        assertEquals(7, Orchestrator.positiveInteger(" 7 "));
        assertNull(Orchestrator.positiveInteger(null));
        assertNull(Orchestrator.positiveInteger(" "));
        assertNull(Orchestrator.positiveInteger("0"));
        assertNull(Orchestrator.positiveInteger("x"));
        assertEquals(1440, Orchestrator.positiveLong(null, 1440, "age"));
        assertEquals(5, Orchestrator.positiveLong(5, 1440, "age"));
        assertThrows(IllegalArgumentException.class, () -> Orchestrator.positiveLong("5", 1440, "age"));
        assertThrows(IllegalArgumentException.class, () -> Orchestrator.positiveLong(0, 1440, "age"));
    }

    @Test
    void budgetComesFromEnvironmentThenConfigThenDefault() {
        assertEquals(RunBudget.DEFAULT_SECONDS, RunBudget.seconds(EMPTY, NO_ENV));
        assertEquals(90, RunBudget.seconds(new AIVConfig(List.of(), Map.of("max_seconds", 90)), NO_ENV));
        assertEquals(30, RunBudget.seconds(new AIVConfig(List.of(), Map.of("max_seconds", 90)), k -> " 30 "));
        assertEquals(90, RunBudget.seconds(new AIVConfig(List.of(), Map.of("max_seconds", "90.9")), k -> " "));
        assertThrows(IllegalArgumentException.class, () -> RunBudget.seconds(EMPTY, k -> "soon"));
    }

    @Test
    void blockingGatesRunFirstAndSlowAdvisoryGatesLast() {
        assertEquals(0, RunBudget.order("syntax"));
        assertEquals(1, RunBudget.order("dependency"));
        assertEquals(2, RunBudget.order("duplication"));
    }

    @Test
    void withoutABudgetTheGateRunsOnTheCallingThread() {
        RunBudget off = RunBudget.start(new AIVConfig(List.of(), Map.of("max_seconds", 0)), NO_ENV, System::nanoTime);
        Thread caller = Thread.currentThread();
        GateResult r = off.run(gate("g", c -> new GateResult("g", true, Thread.currentThread() == caller ? "same" : "other")), ctx(1));
        assertEquals("same", r.getMessage());
        assertNull(off.notice());
        off.close();
    }

    @Test
    void aGateInsideTheBudgetReturnsItsOwnResult() {
        RunBudget budget = RunBudget.start(EMPTY, NO_ENV, System::nanoTime);
        GateResult expected = GateResult.pass("g");
        assertSame(expected, budget.run(gate("g", c -> expected), ctx(1)));
        assertSame(expected, budget.run(gate("g", c -> expected), ctx(1)), "the worker thread is reused");
        assertNull(budget.notice());
        budget.close();
    }

    @Test
    void aGateOverTheBudgetIsAbandonedAndLaterGatesAreNotStarted() {
        RunBudget budget = RunBudget.start(EMPTY, k -> "1", System::nanoTime);
        GateResult slow = budget.run(gate("slow", c -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return GateResult.pass("slow");
        }), ctx(1));
        assertTrue(slow.isPassed());
        assertEquals("SKIPPED: run budget of 1s reached; gate stopped before it finished", slow.getMessage());
        GateResult next = budget.run(gate("next", c -> GateResult.pass("next")), ctx(1));
        assertEquals("SKIPPED: run budget of 1s reached; gate not started", next.getMessage());
        assertEquals("[RUN-BUDGET] run budget of 1s reached; not checked by: slow, next."
                + " Raise max_seconds (or AIV_MAX_SECONDS) to check them.", budget.notice());
        budget.close();
        // Both show up as "not checked", so a pass is never read as a complete run.
        assertEquals(2, NotChecked.of(new AIVResult(true, List.of(slow, next), List.of())).size());
    }

    @Test
    void aGateTimeoutSkipsOnlyThatGateAndLaterGatesStillRun() {
        RunBudget budget = RunBudget.start(EMPTY, NO_ENV, System::nanoTime);
        try {
            GateResult slow = budget.run(gate("slow", c -> {
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
                return GateResult.pass("slow");
            }), ctx(1), 1);
            assertTrue(slow.isPassed());
            assertEquals("SKIPPED slow: exceeded gate_timeout_seconds=1", slow.getMessage());
            GateResult expected = GateResult.pass("next");
            assertSame(expected, budget.run(gate("next", c -> expected), ctx(1), 5));
            assertNull(budget.notice());
        } finally {
            budget.close();
        }
    }

    @Test
    void anExpiredClockSkipsWithoutStartingAThread() {
        AtomicLong now = new AtomicLong();
        RunBudget budget = RunBudget.start(EMPTY, k -> "5", now::get);
        now.set(java.util.concurrent.TimeUnit.SECONDS.toNanos(6));
        assertTrue(budget.run(gate("late", c -> GateResult.fail("late", "x")), ctx(1)).isPassed());
        budget.close(); // no worker was created
    }

    @Test
    void gateFailuresAndInterruptsSurfaceUnchanged() {
        RunBudget budget = RunBudget.start(EMPTY, NO_ENV, System::nanoTime);
        IllegalArgumentException bad = assertThrows(IllegalArgumentException.class,
                () -> budget.run(gate("g", c -> { throw new IllegalArgumentException("bad config"); }), ctx(1)));
        assertEquals("bad config", bad.getMessage());
        assertThrows(StackOverflowError.class,
                () -> budget.run(gate("g", c -> { throw new StackOverflowError(); }), ctx(1)));
        Thread.currentThread().interrupt();
        GateResult interrupted = budget.run(gate("g", c -> GateResult.pass("g")), ctx(1));
        assertTrue(Thread.interrupted(), "the interrupt flag is restored");
        assertTrue(interrupted.getMessage().contains("interrupted"));
        budget.close();
    }

    // ---- pull-request facts ----

    @Test
    void readsAivFactsAndJinxOutput() {
        PrFacts own = PrFacts.parse("""
                {"duplicate_of": [
                   {"number": 50702, "score": 0.91, "source": "jinx", "reasons": ["shares 4 of 5 changed files", "x"]},
                   {"number": 50703, "score": 0.2},
                   {"number": 50704, "same_author": true},
                   {"number": 0}, {"title": "no number"},
                   {"number": 50705},
                   {"number": 50706, "source": "triage"},
                   {"number": 50707}],
                 "author_open_prs": 14, "author_open_pr_limit": 10}""");
        assertNull(own.warning());
        assertTrue(own.overQueueLimit());
        assertEquals(PrFacts.MAX_DUPLICATES, own.duplicates().size());
        assertEquals("possible duplicate of #50702 (jinx, score 0.91): shares 4 of 5 changed files",
                own.duplicates().get(0).describe());
        assertEquals("possible duplicate of #50705", own.duplicates().get(1).describe());
        assertEquals("possible duplicate of #50706 (triage)", own.duplicates().get(2).describe());

        PrFacts jinx = PrFacts.parse("""
                {"pr": 7, "threshold": 0.5, "matches": [
                   {"number": 40, "score": 1.0, "reasons": ["one PR links to the other (#40)"], "flag": true},
                   {"number": 41, "score": 0.05, "flag": false}]}""");
        assertEquals(1, jinx.duplicates().size());
        assertEquals("possible duplicate of #40 (jinx, score 1.00): one PR links to the other (#40)",
                jinx.duplicates().get(0).describe());
        assertFalse(jinx.overQueueLimit());
        assertFalse(PrFacts.parse("{\"author_open_prs\": 3, \"author_open_pr_limit\": 10}").overQueueLimit());
        assertFalse(PrFacts.parse("{\"author_open_prs\": 3, \"author_open_pr_limit\": 0}").overQueueLimit());
        assertFalse(PrFacts.parse("{\"author_open_prs\": 3}").overQueueLimit());
        assertFalse(PrFacts.parse("{\"author_open_pr_limit\": 3}").overQueueLimit());
    }

    @Test
    void factTextCannotReshapeTheTicket() {
        assertEquals("a b c", PrFacts.oneLine("a\n|b`<c>"));
        assertEquals(123, PrFacts.oneLine("x".repeat(500)).length());
    }

    @Test
    void validatesRepositoryPrHeadAndFreshnessBindings() {
        java.time.Instant now = java.time.Instant.parse("2026-12-26T12:00:00Z");
        String json = "{\"repository\":\"o/r\",\"pull_request\":7,"
                + "\"head_sha\":\"abcdef0123456789abcdef0123456789abcdef01\","
                + "\"generated_at\":\"2026-12-26T11:30:00Z\","
                + "\"duplicate_of\":[{\"number\":9}]}";
        PrFacts bound = PrFacts.parse(json).validateBinding("o/r", 7,
                "abcdef0123456789abcdef0123456789abcdef01", now, 60);
        assertNull(bound.warning());
        assertEquals(1, bound.duplicates().size());
        assertNull(PrFacts.parse(json).validateBinding("O/R", 7, "abcdef0", now, 60).warning());

        assertTrue(PrFacts.parse(json).validateBinding("other/r", 7, "abcdef0", now, 60)
                .warning().contains("repository binding"));
        assertTrue(PrFacts.parse(json).validateBinding("o/r", 8, "abcdef0", now, 60)
                .warning().contains("pull_request binding"));
        assertTrue(PrFacts.parse(json).validateBinding("o/r", 7, "1234567", now, 60)
                .warning().contains("head_sha binding"));
        assertTrue(PrFacts.parse(json.replace("11:30", "10:00")).validateBinding("o/r", 7, "abcdef0", now, 60)
                .warning().contains("older than 60"));
        assertTrue(PrFacts.parse(json.replace("11:30", "12:06")).validateBinding("o/r", 7, "abcdef0", now, 60)
                .warning().contains("future"));
        assertTrue(PrFacts.parse(json.replace("2026-12-26T11:30:00Z", "bad-time")).warning()
                .contains("generated_at"));

        PrFacts legacy = PrFacts.parse("{\"pr\":7,\"matches\":[{\"number\":9,\"score\":1,\"flag\":true}]}")
                .validateBinding("o/r", 7, "abcdef0", now, 60);
        assertEquals(1, legacy.duplicates().size(), "legacy Jinx output still routes because facts cannot block");
        assertTrue(legacy.warning().contains("legacy/unbound"));
        assertSame(PrFacts.EMPTY, PrFacts.EMPTY.validateBinding("o/r", 7, "abcdef0", now, 60));
    }

    @Test
    void aBadFactsFileIsIgnoredWithAWarning(@TempDir Path dir) throws Exception {
        assertSame(PrFacts.EMPTY, PrFacts.load(dir, null));
        assertSame(PrFacts.EMPTY, PrFacts.load(dir, " "));
        assertEquals("[PR-FACTS] ignored: file not found", PrFacts.load(dir, "missing.json").warning());
        assertEquals("[PR-FACTS] ignored: not valid JSON", PrFacts.parse("{oops").warning());
        assertEquals("[PR-FACTS] ignored: top level is not a JSON object", PrFacts.parse("[1]").warning());
        assertEquals("[PR-FACTS] ignored: InvalidPathException", PrFacts.load(dir, "bad\u0000name").warning());
        Path big = dir.resolve("big.json");
        Files.writeString(big, "{\"x\": \"" + "a".repeat((int) PrFacts.MAX_BYTES) + "\"}", StandardCharsets.UTF_8);
        assertTrue(PrFacts.load(dir, "big.json").warning().contains("larger than"));
        Path ok = dir.resolve("facts.json");
        Files.writeString(ok, "{\"duplicate_of\": [{\"number\": 9}]}", StandardCharsets.UTF_8);
        assertEquals(1, PrFacts.load(dir, "facts.json").duplicates().size());
        assertEquals(1, PrFacts.load(null, ok.toString()).duplicates().size());
        assertTrue(PrFacts.EMPTY.duplicates().isEmpty());
    }

    @Test
    void duplicateAndQueueFactsRouteToTriagePolicyWithoutBlocking() {
        PrFacts dup = PrFacts.parse("{\"duplicate_of\": [{\"number\": 50702, \"score\": 0.9, \"source\": \"jinx\"}],"
                + " \"author_open_prs\": 12, \"author_open_pr_limit\": 10}");
        ReviewDisposition d = ReviewShapeAnalyzer.analyze(ctx(2), List.of(), NO_ENV, dup);
        assertEquals(ReviewDisposition.TRIAGE_POLICY, d.disposition());
        assertEquals(List.of("possible duplicate of #50702 (jinx, score 0.90)",
                "contributor is over the repository open-PR limit"), d.reasons());

        ReviewDisposition queueOnly = ReviewShapeAnalyzer.analyze(ctx(2), List.of(), NO_ENV,
                PrFacts.parse("{\"author_open_prs\": 12, \"author_open_pr_limit\": 10}"));
        assertEquals(List.of("contributor is over the repository open-PR limit"), queueOnly.reasons());

        ReviewDisposition flagOnly = ReviewShapeAnalyzer.analyze(ctx(2), List.of(), k -> "AIV_PR_DUPLICATE".equals(k) ? "true" : null);
        assertEquals(List.of("linked work appears to have another active pull request"), flagOnly.reasons());

        GateResult hard = GateResult.fail("syntax", "bad",
                List.of(io.github.vaquarkhan.aiv.model.Finding.atLine("syntax.parse", "a.java", 1, "bad")));
        assertEquals(ReviewDisposition.RETURN_TO_AUTHOR,
                ReviewShapeAnalyzer.analyze(ctx(2), List.of(hard), NO_ENV, dup).disposition(), "a hard finding wins");
    }

    // ---- wiring ----

    @Test
    void orchestratorReportsBudgetAndFactsThroughNotices(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("facts.json"), "{\"duplicate_of\": [{\"number\": 12}]}", StandardCharsets.UTF_8);
        List<AIVConfig.GateConfig> onlyPass = List.of(
                new AIVConfig.GateConfig("pass", true, Map.of()),
                new AIVConfig.GateConfig("disabled", false, Map.of()),
                new AIVConfig.GateConfig("fail", false, Map.of()),
                new AIVConfig.GateConfig("afterfail", false, Map.of()),
                new AIVConfig.GateConfig("assert-files", false, Map.of()),
                new AIVConfig.GateConfig("default-enabled", false, Map.of()),
                new AIVConfig.GateConfig("doc-integrity", false, Map.of()));
        List<AIVResult> results = new ArrayList<>();
        Orchestrator orch = new Orchestrator((ws, b, h) -> new Diff(b, h, List.of(), ""),
                ws -> new AIVConfig(onlyPass, Map.of("pr_facts", "facts.json")), results::add);
        AtomicLong now = new AtomicLong();
        orch.env = k -> "AIV_MAX_SECONDS".equals(k) ? "5" : null;
        orch.clock = () -> now.getAndAdd(java.util.concurrent.TimeUnit.SECONDS.toNanos(10));
        assertEquals(0, orch.run(dir, "main", "HEAD"));
        List<String> notices = results.get(0).getNotices();
        assertTrue(notices.stream().anyMatch(n -> n.startsWith("[RUN-BUDGET] run budget of 5s reached; not checked by: pass")),
                notices.toString());
        assertEquals(ReviewDisposition.TRIAGE_POLICY,
                ReviewDisposition.fromNotices(notices).orElseThrow().disposition());

        results.clear();
        Orchestrator bad = new Orchestrator((ws, b, h) -> new Diff(b, h, List.of(), ""),
                ws -> new AIVConfig(onlyPass, Map.of()), results::add);
        bad.env = k -> "AIV_PR_FACTS".equals(k) ? "missing.json" : null;
        assertEquals(0, bad.run(dir, "main", "HEAD"));
        assertTrue(results.get(0).getNotices().contains("[PR-FACTS] ignored: file not found"));
        assertEquals(ReviewDisposition.NORMAL_REVIEW,
                ReviewDisposition.fromNotices(results.get(0).getNotices()).orElseThrow().disposition());
    }
}
