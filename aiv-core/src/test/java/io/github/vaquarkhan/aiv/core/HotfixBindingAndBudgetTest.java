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
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.ReviewDisposition;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HotfixBindingAndBudgetTest {

    private static final String HEAD = "a".repeat(40);
    private static final String MERGE = "b".repeat(40);
    private static final String OTHER = "c".repeat(40);

    private static final Finding FINDING = Finding.atLine("test-adequacy.weakened-test", "a.py", 1, "m");
    private static final AIVContext CTX = new AIVContext(Path.of("."), new Diff("b", "h",
            List.of(new ChangedFile("a.py", ChangedFile.ChangeType.MODIFIED, "x")), ""),
            new AIVConfig(List.of(), Map.of()));

    private static List<AIVConfig.GateConfig> gates(boolean advisory) {
        List<AIVConfig.GateConfig> gates = new ArrayList<>();
        for (String id : List.of("pass", "disabled", "afterfail", "assert-files", "default-enabled", "doc-integrity")) {
            gates.add(new AIVConfig.GateConfig(id, false, Map.of()));
        }
        gates.add(new AIVConfig.GateConfig("fail", advisory, Map.of("advisory", true)));
        return gates;
    }

    private static List<String> runFacts(Path dir, String factSha, Map<String, String> env) throws Exception {
        Files.writeString(dir.resolve("facts.json"), "{\"repository\":\"o/r\",\"pull_request\":7,"
                + "\"head_sha\":\"" + factSha + "\",\"generated_at\":\"" + Instant.now() + "\","
                + "\"duplicate_of\":[{\"number\":12}]}");
        Map<String, String> values = new HashMap<>(env);
        values.put("GITHUB_REPOSITORY", "o/r");
        values.put("AIV_GITHUB_PR_NUMBER", "7");
        List<AIVResult> results = new ArrayList<>();
        Orchestrator orch = new Orchestrator((ws, b, h) -> new Diff(b, h, List.of(), ""),
                ws -> new AIVConfig(gates(false), Map.of("pr_facts", "facts.json")), results::add);
        orch.env = values::get;
        assertEquals(0, orch.run(dir, "main", "HEAD"));
        return results.get(0).getNotices();
    }

    private static void assertRouted(List<String> notices) {
        assertEquals(ReviewDisposition.TRIAGE_POLICY,
                ReviewDisposition.fromNotices(notices).orElseThrow().disposition(), notices.toString());
        assertFalse(notices.stream().anyMatch(n -> n.startsWith("[PR-FACTS]")), notices.toString());
    }

    private static void assertIgnored(List<String> notices) {
        assertTrue(notices.contains("[PR-FACTS] ignored: head_sha binding does not match this run"),
                notices.toString());
        assertEquals(ReviewDisposition.NORMAL_REVIEW,
                ReviewDisposition.fromNotices(notices).orElseThrow().disposition());
    }

    @Test
    void prFactsBindToThePullRequestHead(@TempDir Path dir) throws Exception {
        Map<String, String> pr = Map.of("GITHUB_SHA", MERGE, "AIV_PR_FACTS_HEAD_SHA", HEAD);
        assertRouted(runFacts(dir, HEAD, pr));
        assertRouted(runFacts(dir, MERGE, pr)); // facts bound to this run's workflow commit remain valid
        assertIgnored(runFacts(dir, OTHER, pr));

        Map<String, String> push = Map.of("GITHUB_SHA", MERGE, "AIV_PR_FACTS_HEAD_SHA", "");
        assertRouted(runFacts(dir, MERGE, push));
        assertIgnored(runFacts(dir, HEAD, push));

        Map<String, String> explicit = Map.of("GITHUB_SHA", MERGE, "AIV_PR_FACTS_HEAD_SHA", HEAD,
                "AIV_GITHUB_HEAD_SHA", OTHER);
        assertRouted(runFacts(dir, OTHER, explicit));
        assertIgnored(runFacts(dir, HEAD, explicit));
        assertIgnored(runFacts(dir, MERGE, explicit));

        assertRouted(runFacts(dir, HEAD, Map.of("AIV_PR_FACTS_HEAD_SHA", HEAD)));
        Files.writeString(dir.resolve("unbound.json"), "{}");
        assertFalse(PrFacts.load(dir, "unbound.json").matchesHead(HEAD));
    }

    @Test
    void actionPassesPullRequestHeadOnlyForPrFacts() throws Exception {
        Path action = Path.of("..", "action.yml");
        if (!Files.exists(action)) {
            action = Path.of("action.yml");
        }
        String text = Files.readString(action);
        assertTrue(text.contains("AIV_PR_FACTS_HEAD_SHA: ${{ github.event.pull_request.head.sha }}"));
        assertTrue(text.contains("GITHUB_SHA: ${{ github.sha }}"));
        assertFalse(text.contains("AIV_GITHUB_HEAD_SHA:"));
    }

    @Test
    void orchestratorAppliesItsRunBudgetToAdjudication(@TempDir Path dir) {
        List<AIVResult> results = new ArrayList<>();
        List<AIVConfig.GateConfig> gates = gates(true);
        Orchestrator orch = new Orchestrator((ws, b, h) -> new Diff(b, h, List.of(), ""),
                ws -> new AIVConfig(gates, Map.of("test_budget_adjudicator", true, "max_seconds", 30)), results::add);
        orch.env = k -> null;
        assertEquals(0, orch.run(dir, "main", "HEAD"));
        assertTrue(results.get(0).getNotices().stream().anyMatch(n -> n.contains("bounded test adjudication")),
                results.get(0).getNotices().toString());

        results.clear();
        Orchestrator unbounded = new Orchestrator((ws, b, h) -> new Diff(b, h, List.of(), ""),
                ws -> new AIVConfig(gates, Map.of("test_budget_adjudicator", true, "max_seconds", 0)), results::add);
        unbounded.env = k -> null;
        assertEquals(0, unbounded.run(dir, "main", "HEAD"));
        assertTrue(results.get(0).getNotices().stream().anyMatch(n -> n.contains("unbounded test adjudication")),
                results.get(0).getNotices().toString());
    }

    private static FindingAdjudicator legacy(Function<List<Finding>, FindingAdjudicator.Verdicts> body) {
        return new FindingAdjudicator() {
            @Override
            public boolean enabled(AIVContext context) {
                return true;
            }

            @Override
            public Verdicts adjudicate(AIVContext context, List<Finding> findings) {
                return body.apply(findings);
            }
        };
    }

    private static FindingAdjudicator.Verdicts noise() {
        return new FindingAdjudicator.Verdicts(List.of(FindingAdjudicator.Label.LIKELY_NOISE), "done");
    }

    private static RunBudget budget(int seconds, AtomicLong clock) {
        return RunBudget.start(new AIVConfig(List.of(), Map.of("max_seconds", seconds)), k -> null, clock::get);
    }

    private static ReviewDisposition analyze(RunBudget budget, FindingAdjudicator adjudicator, List<String> notices) {
        return ReviewShapeAnalyzer.analyze(CTX,
                List.of(GateResult.advisory("test-adequacy", "m", List.of(FINDING))),
                k -> null, PrFacts.EMPTY, List.of(adjudicator), notices, budget);
    }

    @Test
    void adjudicationReceivesOnlyTheRemainingRunBudget() {
        AtomicLong clock = new AtomicLong();
        RunBudget budget = budget(10, clock);
        clock.set(TimeUnit.SECONDS.toNanos(7));
        AtomicReference<Duration> received = new AtomicReference<>();
        FindingAdjudicator timed = new FindingAdjudicator() {
            @Override
            public boolean enabled(AIVContext context) {
                return true;
            }

            @Override
            public Verdicts adjudicate(AIVContext context, List<Finding> findings) {
                received.set((Duration) context.getMetadata().get(AIVContext.ADJUDICATION_REMAINING));
                return noise();
            }
        };
        List<String> notices = new ArrayList<>();
        assertEquals(1, analyze(budget, timed, notices).adjudicatedNoise().size());
        assertEquals(Duration.ofSeconds(3), received.get());

        assertEquals(1, analyze(budget, legacy(f -> noise()), new ArrayList<>()).adjudicatedNoise().size());

        clock.set(TimeUnit.SECONDS.toNanos(10));
        List<String> expired = new ArrayList<>();
        ReviewDisposition skipped = analyze(budget,
                legacy(f -> { throw new AssertionError("expired budget must not call the adjudicator"); }), expired);
        assertTrue(skipped.adjudicatedNoise().isEmpty());
        assertTrue(skipped.showFinding(false, FINDING));
        assertTrue(expired.get(0).contains("[ADJUDICATION] skipped: run budget of 10s reached"), expired.toString());

        RunBudget disabled = budget(0, clock);
        Thread caller = Thread.currentThread();
        assertEquals(1, analyze(disabled, legacy(f -> {
            assertSame(caller, Thread.currentThread());
            return noise();
        }), new ArrayList<>()).adjudicatedNoise().size());
    }

    @Test
    void slowAdjudicationStopsAtTheRunBudget() {
        RunBudget budget = RunBudget.start(new AIVConfig(List.of(), Map.of("max_seconds", 1)),
                k -> null, System::nanoTime);
        CountDownLatch interrupted = new CountDownLatch(1);
        List<String> notices = new ArrayList<>();
        ReviewDisposition result = analyze(budget, legacy(f -> {
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException stopped) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return noise();
        }), notices);
        assertTrue(result.adjudicatedNoise().isEmpty());
        assertTrue(notices.get(0).contains("[ADJUDICATION] skipped: run budget of 1s reached"), notices.toString());
        assertEquals(0, budget.remainingNanos());
        try {
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void adjudicationFailuresAndInterruptionsPropagate() {
        RunBudget budget = budget(10, new AtomicLong());
        IllegalStateException failure = new IllegalStateException("failed");
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> budget.adjudicate(legacy(f -> { throw failure; }), CTX, List.of(FINDING))));
        AssertionError error = new AssertionError("fatal");
        assertSame(error, assertThrows(AssertionError.class,
                () -> budget.adjudicate(legacy(f -> { throw error; }), CTX, List.of(FINDING))));

        Thread.currentThread().interrupt();
        try {
            RunBudget.AdjudicationStopped stopped = assertThrows(RunBudget.AdjudicationStopped.class,
                    () -> budget.adjudicate(legacy(f -> {
                        try {
                            new CountDownLatch(1).await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return noise();
                    }), CTX, List.of(FINDING)));
            assertTrue(stopped.getMessage().contains("interrupted"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
