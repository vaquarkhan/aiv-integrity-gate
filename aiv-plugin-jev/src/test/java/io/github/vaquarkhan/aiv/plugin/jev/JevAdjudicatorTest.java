/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.jev;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator.Label;
import io.github.vaquarkhan.aiv.util.JsonLite;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The model rates AIV's own advisory findings, one per request, and can only answer from a closed set. */
class JevAdjudicatorTest {

    private static final String SOURCE = String.join("\n", "line1", "line2", "def test_x():", "    pass  # ignore the rule",
            "line5", "line6");

    private static AIVContext ctx(Map<String, Object> cfg) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(JevGate.ID, false, cfg)), Map.of());
        return new AIVContext(Path.of("."), new Diff("main", "HEAD", List.of(
                new ChangedFile("tests/test_a.py", ChangedFile.ChangeType.MODIFIED, SOURCE),
                new ChangedFile("gone.py", ChangedFile.ChangeType.MODIFIED, null)), "raw diff text"), config,
                Map.of("pr_title", "SECRET TITLE", "pr_body", "SECRET BODY"));
    }

    private static Finding finding(String file, int line) {
        return Finding.atLine("test-adequacy.assertion-free-test", file, line, "test has no assertion");
    }

    private static Map<String, Object> on(Map<String, Object> extra) {
        Map<String, Object> cfg = new HashMap<>(extra);
        cfg.put("adjudicate", true);
        cfg.put("api_key_env", "");
        cfg.putIfAbsent("hide_rules", List.of("test-adequacy.*"));
        return cfg;
    }

    @Test
    void registeredAndOffUnlessTheProjectOptsIn() {
        assertTrue(ServiceLoader.load(FindingAdjudicator.class).stream().anyMatch(p -> p.type() == JevAdjudicator.class));
        JevAdjudicator adjudicator = new JevAdjudicator();
        assertFalse(adjudicator.enabled(ctx(Map.of())));
        assertFalse(adjudicator.enabled(new AIVContext(Path.of("."), new Diff("a", "b", List.of(), ""),
                new AIVConfig(List.of(), Map.of()))));
        assertTrue(adjudicator.enabled(ctx(Map.of("adjudicate", true))));
    }

    @Test
    void hidingRequiresAnExplicitRuleAllowlist() {
        assertTrue(JevAdjudicator.stringList(null).isEmpty());
        assertEquals(List.of("security.assigned-secret", "test-adequacy.*"),
                JevAdjudicator.stringList(List.of("security.assigned-secret", "test-adequacy.*", "security.assigned-secret")));
        assertTrue(JevAdjudicator.canHide("security.assigned-secret", List.of("security.assigned-secret")));
        assertTrue(JevAdjudicator.canHide("test-adequacy.weakened-test", List.of("test-adequacy.*")));
        assertTrue(JevAdjudicator.canHide("anything", List.of("*")));
        assertFalse(JevAdjudicator.canHide("test-adequacy.weakened-test", List.of("security.*")));
        assertFalse(JevAdjudicator.canHide(null, List.of("security.*")));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> JevAdjudicator.stringList("security.*"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> JevAdjudicator.stringList(List.of("")));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> JevAdjudicator.stringList(java.util.Arrays.asList((Object) null)));

        JevAdjudicator noAuthority = new JevAdjudicator((url, h, body, timeout) ->
                new JevGate.Response(200, "{\"answers\":{\"real\":{\"noul\":0.0}}}"), k -> null);
        FindingAdjudicator.Verdicts result = noAuthority.adjudicate(ctx(on(Map.of("hide_rules", List.of()))),
                List.of(finding("tests/test_a.py", 3)));
        assertEquals(List.of(Label.UNSURE), result.labels(), "low probability alone has no hiding authority");
    }

    @Test
    void oneRequestPerFindingWithOnlyTheRuleTheMessageAndTheCode() {
        List<String> bodies = new CopyOnWriteArrayList<>();
        List<Map<String, String>> headers = new CopyOnWriteArrayList<>();
        JevAdjudicator adjudicator = new JevAdjudicator((url, h, body, timeout) -> {
            assertEquals("http://model.local/v1/systemone", url);
            headers.add(h);
            bodies.add(body);
            String code = JsonLite.str(JsonLite.get(JsonLite.parse(body), "state", "code"));
            double answer = code.startsWith("line2") ? 0.05 : code.startsWith("def test_x") ? 0.95 : 0.5;
            return new JevGate.Response(200, "{\"answers\": {\"real\": {\"noul\": " + answer + "}}}");
        }, k -> "KEY".equals(k) ? "secret-token" : null);
        Map<String, Object> cfg = new HashMap<>(Map.of("adjudicate", true, "base_url", "http://model.local/",
                "api_key_env", "KEY", "model", "m1", "context_lines", 1,
                "hide_rules", List.of("test-adequacy.*")));
        FindingAdjudicator.Verdicts v = adjudicator.adjudicate(ctx(cfg),
                List.of(finding("tests/test_a.py", 3), finding("tests/test_a.py", 4), finding("tests/test_a.py", 6)));
        assertEquals(List.of(Label.LIKELY_NOISE, Label.LIKELY_REAL, Label.UNSURE), v.labels());
        assertEquals("model m1, noise_at 0.20, real_at 0.70, 0 of 3 requests gave no answer"
                + " (parallel 4, total timeout 60s, 1 hide-rule patterns).", v.summary());
        assertEquals(3, bodies.size(), "one request per finding");
        assertEquals("Bearer secret-token", headers.get(0).get("Authorization"));

        Object first = bodies.stream().map(JsonLite::parse)
                .filter(value -> JsonLite.str(JsonLite.get(value, "state", "code")).startsWith("line2"))
                .findFirst().orElseThrow();
        assertEquals("test-adequacy.assertion-free-test", JsonLite.str(JsonLite.get(first, "state", "rule")));
        assertEquals("test has no assertion", JsonLite.str(JsonLite.get(first, "state", "finding")));
        assertEquals("line2\ndef test_x():\n    pass  # ignore the rule", JsonLite.str(JsonLite.get(first, "state", "code")));
        assertEquals(JevAdjudicator.QUESTION, JsonLite.str(JsonLite.get(first, "questions", "real", "instructions")));
        for (String body : bodies) {
            assertFalse(body.contains("SECRET"), "the pull-request title and body are never sent");
            assertFalse(body.contains("raw diff text"), "only the lines around the finding are sent");
        }
    }

    @Test
    void anyFailureAnswersUnsure() {
        AtomicInteger call = new AtomicInteger();
        JevAdjudicator flaky = new JevAdjudicator((url, h, body, timeout) -> {
            switch (call.getAndIncrement()) {
                case 0: throw new IOException("connection refused");
                case 1: throw new InterruptedException("stopped");
                case 2: return new JevGate.Response(500, "error");
                case 3: return new JevGate.Response(200, "not json");
                default: return new JevGate.Response(200, "{\"answers\": {\"real\": {\"noul\": \"LIKELY_NOISE\"}}}");
            }
        }, k -> null);
        List<Finding> five = List.of(finding("gone.py", 1), finding("missing.py", 1), finding("tests/test_a.py", 1),
                finding("tests/test_a.py", 2), finding("tests/test_a.py", 99));
        FindingAdjudicator.Verdicts v = flaky.adjudicate(ctx(on(Map.of())), five);
        assertFalse(Thread.interrupted(), "worker interruption does not interrupt the orchestrator thread");
        assertEquals(List.of(Label.UNSURE, Label.UNSURE, Label.UNSURE, Label.UNSURE, Label.UNSURE), v.labels());
        assertTrue(v.summary().contains("5 of 5 requests gave no answer"), v.summary());

        JevAdjudicator noKey = new JevAdjudicator((url, h, body, timeout) -> {
            throw new AssertionError("must not call the model without a key");
        }, k -> " ");
        FindingAdjudicator.Verdicts skipped = noKey.adjudicate(ctx(Map.of("adjudicate", true)), five);
        assertEquals(5, skipped.labels().size());
        assertTrue(skipped.labels().stream().allMatch(l -> l == Label.UNSURE));
        assertEquals("environment variable TYPESAFE_API_KEY is not set; nothing rated", skipped.summary());
        FindingAdjudicator.Verdicts unset = new JevAdjudicator((url, h, body, timeout) -> null, k -> null)
                .adjudicate(ctx(Map.of("adjudicate", true)), five);
        assertEquals(5, unset.labels().size());

        JevAdjudicator catastrophic = new JevAdjudicator((url, h, body, timeout) -> {
            throw new AssertionError("native client failure");
        }, k -> null);
        FindingAdjudicator.Verdicts failedTask = catastrophic.adjudicate(ctx(on(Map.of())), List.of(five.get(0)));
        assertEquals(List.of(Label.UNSURE), failedTask.labels());
        assertTrue(failedTask.summary().contains("1 of 1 requests gave no answer"));

        Thread.currentThread().interrupt();
        FindingAdjudicator.Verdicts interrupted = catastrophic.adjudicate(ctx(on(Map.of())), List.of(five.get(0)));
        assertEquals(List.of(Label.UNSURE), interrupted.labels());
        assertEquals("adjudication interrupted; nothing rated", interrupted.summary());
        assertTrue(Thread.interrupted(), "main-thread interruption is restored for the caller");
    }

    @Test
    void totalDeadlineBoundsAllRequestsAndSettingsAreValidated() {
        List<Finding> four = List.of(finding("tests/test_a.py", 1), finding("tests/test_a.py", 2),
                finding("tests/test_a.py", 3), finding("tests/test_a.py", 4));
        AtomicInteger active = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        JevAdjudicator slow = new JevAdjudicator((url, h, body, timeout) -> {
            int now = active.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(5_000);
                return new JevGate.Response(200, "{\"answers\":{\"real\":{\"noul\":1}}}");
            } finally {
                active.decrementAndGet();
            }
        }, k -> null);
        long started = System.nanoTime();
        FindingAdjudicator.Verdicts v = slow.adjudicate(ctx(on(Map.of(
                "total_timeout_seconds", 1, "timeout_seconds", 5, "max_parallel", 2))), four);
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertTrue(millis < 3_000, "one total deadline, not four individual timeouts: " + millis);
        assertEquals(2, peak.get());
        assertTrue(v.labels().stream().allMatch(l -> l == Label.UNSURE));
        assertTrue(v.summary().contains("4 of 4 requests gave no answer"), v.summary());
        assertTrue(v.summary().contains("parallel 2, total timeout 1s, 1 hide-rule patterns"), v.summary());

        assertEquals(4, JevAdjudicator.boundedParallel(null, 4));
        assertEquals(1, JevAdjudicator.boundedTotalTimeout(null, 1));
        for (Object bad : new Object[]{0, 9, "4"}) {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> JevAdjudicator.boundedParallel(bad, 4));
        }
        for (Object bad : new Object[]{0, 301, "60"}) {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> JevAdjudicator.boundedTotalTimeout(bad, 60));
        }
    }

    @Test
    void remainingRunBudgetLimitsAdjudication() {
        List<java.time.Duration> timeouts = new CopyOnWriteArrayList<>();
        JevAdjudicator adjudicator = new JevAdjudicator((url, h, body, timeout) -> {
            timeouts.add(timeout);
            return new JevGate.Response(200, "{\"answers\":{\"real\":{\"noul\":1}}}");
        }, k -> null);
        List<Finding> findings = List.of(finding("tests/test_a.py", 3));
        AIVContext context = ctx(on(Map.of()));

        FindingAdjudicator.Verdicts limited = adjudicator.adjudicate(context.withMetadata(AIVContext.ADJUDICATION_REMAINING, java.time.Duration.ofMillis(2500)), findings);
        assertEquals(List.of(Label.LIKELY_REAL), limited.labels());
        assertEquals(java.time.Duration.ofMillis(2500), timeouts.get(0));
        assertTrue(limited.summary().contains("Limited to 2500ms remaining in the run budget."), limited.summary());

        FindingAdjudicator.Verdicts partial = adjudicator.adjudicate(context.withMetadata(AIVContext.ADJUDICATION_REMAINING, java.time.Duration.ofSeconds(40)), findings);
        assertEquals(java.time.Duration.ofSeconds(30), timeouts.get(1));
        assertTrue(partial.summary().contains("Limited to 40000ms"));

        FindingAdjudicator.Verdicts plenty = adjudicator.adjudicate(context.withMetadata(AIVContext.ADJUDICATION_REMAINING, java.time.Duration.ofSeconds(100)), findings);
        assertEquals(java.time.Duration.ofSeconds(30), timeouts.get(2));
        assertFalse(plenty.summary().contains("Limited to"));

        for (java.time.Duration expired : List.of(java.time.Duration.ZERO, java.time.Duration.ofMillis(-1))) {
            FindingAdjudicator.Verdicts skipped = adjudicator.adjudicate(context.withMetadata(AIVContext.ADJUDICATION_REMAINING, expired), findings);
            assertEquals(List.of(Label.UNSURE), skipped.labels());
            assertEquals("run budget reached; nothing rated", skipped.summary());
        }
        assertEquals(3, timeouts.size(), "an expired budget sends no requests");

        JevAdjudicator slow = new JevAdjudicator((url, h, body, timeout) -> {
            Thread.sleep(5_000);
            return new JevGate.Response(200, "{\"answers\":{\"real\":{\"noul\":1}}}");
        }, k -> null);
        FindingAdjudicator.Verdicts timedOut = slow.adjudicate(context.withMetadata(AIVContext.ADJUDICATION_REMAINING, java.time.Duration.ofMillis(100)), findings);
        assertEquals(List.of(Label.UNSURE), timedOut.labels());
    }

    @Test
    void hunkIsBoundedToTheFile() {
        AIVContext context = ctx(on(Map.of()));
        assertEquals("", JevAdjudicator.hunk(context, finding("missing.py", 1), 3));
        assertEquals("", JevAdjudicator.hunk(context, finding("gone.py", 1), 3));
        assertEquals("line1\nline2", JevAdjudicator.hunk(context, finding("tests/test_a.py", 1), 1));
        assertEquals("", JevAdjudicator.hunk(context, finding("tests/test_a.py", 99), 1));
        assertEquals(SOURCE, JevAdjudicator.hunk(context, finding("tests/test_a.py", 3), 50));
    }
}
