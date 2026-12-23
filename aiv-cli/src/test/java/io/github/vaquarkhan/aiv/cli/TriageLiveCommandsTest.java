/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import com.sun.net.httpserver.HttpServer;
import io.github.vaquarkhan.aiv.util.JsonLite;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TriageLiveCommandsTest {

    private HttpServer server;
    private TriageApplyCommand.Http previous;

    @AfterEach
    void stop() {
        if (previous != null) {
            TriageApplyCommand.HTTP = previous;
            previous = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        Main.GITHUB_ENV = System::getenv;
    }

    @Test
    void readinessMapsFindingsToLabels(@TempDir Path dir) throws Exception {
        Path input = dir.resolve("report.json");
        Files.writeString(input, """
                {"schema_version":3,"gates":[
                  {"id":"invariant","blocks_ci":true,"findings":[{"rule_id":"invariant.merge-conflict"}]},
                  {"id":"pr-metadata","blocks_ci":false,"findings":[{"rule_id":"pr-metadata.title"}]},
                  {"id":"test-adequacy","blocks_ci":false,"findings":[{"rule_id":"test-adequacy.missing-tests"}]},
                  {"id":"change-policy","blocks_ci":false,"findings":[{"rule_id":"policy.external-unlinked-source-change"},{"rule_id":" "}]}
                ]}
                """);
        Path out = dir.resolve("ready/out.json");
        assertEquals(0, Main.run(new String[]{"triage", "readiness", "--input", input.toString(), "--output-json", out.toString()}));
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) JsonLite.parse(Files.readString(out));
        assertEquals("aiv-readiness/1", result.get("schema_version"));
        assertEquals(List.of("aiv:needs-fix", "aiv:needs-intent", "aiv:needs-tests", "aiv:needs-issue"), result.get("labels"));
        assertEquals(false, result.get("review_ready"));

        Files.writeString(input, "{\"gates\":[{\"id\":\"syntax\",\"blocks_ci\":false,\"findings\":[]}]}");
        assertEquals(0, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(),
                "--output-json", dir.resolve("clean.json").toString()}));
        @SuppressWarnings("unchecked")
        Map<String, Object> clean = (Map<String, Object>) JsonLite.parse(Files.readString(dir.resolve("clean.json")));
        assertEquals(List.of("aiv:review-ready"), clean.get("labels"));
        assertEquals(true, clean.get("review_ready"));

        Files.writeString(input, "{\"gates\":[{\"id\":\"test-adequacy\",\"blocks_ci\":false,"
                + "\"findings\":[{\"rule_id\":\"test-adequacy.weakened-test\"}]}]}");
        assertEquals(0, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(),
                "--output-json", dir.resolve("weakened.json").toString()}));
        @SuppressWarnings("unchecked")
        Map<String, Object> weakened = (Map<String, Object>) JsonLite.parse(Files.readString(dir.resolve("weakened.json")));
        assertEquals(List.of("aiv:needs-tests"), weakened.get("labels"));
        assertEquals(true, clean.get("fully_checked"));
        assertEquals(List.of(), clean.get("not_checked"));

        String gap = "{\"gate\":\"syntax\",\"rule_id\":\"syntax.unverified\",\"file\":\"web/app.ts\",\"reason\":\"node not available\"}";
        Files.writeString(input, "{\"fully_checked\":false,\"not_checked\":[" + gap + "],"
                + "\"gates\":[{\"id\":\"syntax\",\"blocks_ci\":false,\"findings\":[]}]}");
        assertEquals(0, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(),
                "--output-json", dir.resolve("gaps.json").toString()}));
        @SuppressWarnings("unchecked")
        Map<String, Object> gaps = (Map<String, Object>) JsonLite.parse(Files.readString(dir.resolve("gaps.json")));
        assertEquals(List.of("aiv:review-ready-with-gaps"), gaps.get("labels"));
        assertEquals(false, gaps.get("review_ready"));
        assertEquals(false, gaps.get("fully_checked"));
        assertEquals(List.of(JsonLite.parse(gap)), gaps.get("not_checked"));

        assertEquals(List.of("aiv:review-ready-with-gaps"), TriageReadinessCommand.compose(JsonLite.parse(
                "{\"fully_checked\":false,\"gates\":[]}")).get("labels"));
        assertEquals(List.of("aiv:review-ready-with-gaps"), TriageReadinessCommand.compose(JsonLite.parse(
                "{\"not_checked\":[" + gap + "],\"gates\":[]}")).get("labels"));
        Map<String, Object> gapsWithFindings = TriageReadinessCommand.compose(JsonLite.parse("{\"fully_checked\":false,"
                + "\"not_checked\":[" + gap + "],\"gates\":[{\"id\":\"test-adequacy\",\"findings\":[{\"rule_id\":\"test-adequacy.missing-tests\"}]}]}"));
        assertEquals(List.of("aiv:needs-tests"), gapsWithFindings.get("labels"));
        assertEquals(false, gapsWithFindings.get("fully_checked"));

        Files.writeString(input, "{\"gates\":[\"nope\"]}");
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(),
                "--output-json", dir.resolve("bad.json").toString()}));
        Files.writeString(input, "[]");
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(),
                "--output-json", dir.resolve("bad2.json").toString()}));
        Files.writeString(input, "{\"gates\":{}}");
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(),
                "--output-json", dir.resolve("bad3.json").toString()}));
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness"}));
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--input", input.toString(), "--input", "x"}));
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--output-json", "a", "--output-json", "b",
                "--input", input.toString()}));
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--nope", "x"}));
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--input"}));
        assertEquals(2, TriageReadinessCommand.run(new String[]{"readiness", "--input", dir.resolve("missing.json").toString(),
                "--output-json", dir.resolve("x.json").toString()}));
        assertThrows(IllegalArgumentException.class, () -> TriageReadinessCommand.compose("no"));
    }

    @Test
    void applyLabelsOnlyAfterApproval(@TempDir Path dir) throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger deletes = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int code = 200;
            if ("POST".equals(method) && path.endsWith("/labels") && !path.contains("/issues/")) {
                code = requestBody.contains("exists") ? 422 : 201;
            } else if ("POST".equals(method)) {
                posts.incrementAndGet();
            } else if ("DELETE".equals(method)) {
                deletes.incrementAndGet();
                code = path.contains("/old") ? 404 : 200;
            }
            if (path.contains("/fail") || ((path.contains("/issues/") || "DELETE".equals(method))
                    && (requestBody.contains("boom") || path.contains("boom")))) {
                code = 500;
            }
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        String api = "http://127.0.0.1:" + server.getAddress().getPort();
        Path result = dir.resolve("result.json");
        Files.writeString(result, """
                {"schema_version":"aiv-triage-result/1","decisions":[
                  {"number":7,"proposals":[
                    {"action":"mark-ready","evidence":{"label":"ready-for-maintainer-review"}},
                    {"action":"remove-label","evidence":{"label":"gone"}},
                    {"action":"remove-label","evidence":{"label":"old"}},
                    {"action":"close-pr","evidence":{"fact":"x"}},
                    {"action":"add-label","evidence":{"label":"exists"}}
                  ]},
                  {"number":8}
                ]}
                """);
        Main.GITHUB_ENV = name -> "GITHUB_TOKEN".equals(name) ? "tok" : null;
        assertEquals(2, Main.run(new String[]{"triage", "apply", "--input", result.toString(), "--repo", "acme/widgets"}));
        assertEquals(0, Main.run(new String[]{"triage", "apply", "--input", result.toString(), "--repo", "acme/widgets",
                "--approve-labels", "--api-base", api + "/", "--token-env", "GITHUB_TOKEN"}));
        assertEquals(2, posts.get());
        assertEquals(2, deletes.get());

        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--input", result.toString(),
                "--repo", "acme/widgets", "--api-base", api}, name -> null));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--input", result.toString(),
                "--repo", "bad", "--api-base", api}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--approve-labels",
                "--input", result.toString(), "--repo", "acme/widgets"}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--input", result.toString(),
                "--repo", "acme/widgets", "--bogus", "x"}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--repo", "acme/widgets"}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"nope"}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--input"}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--input", result.toString(),
                "--repo", "acme/widgets", "--repo", "acme/other"}, name -> "tok"));
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--approve-labels", "--input", " ",
                "--repo", "acme/widgets"}, name -> "tok"));

        Files.writeString(result, "{\"schema_version\":\"nope\",\"decisions\":[]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\"}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[\"x\"]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":0,\"proposals\":[]}]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":1,\"proposals\":[\"x\"]}]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":1,\"proposals\":[{\"action\":\"add-label\",\"evidence\":{}}]}]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "[]");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));

        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":1,\"proposals\":[{\"action\":\"add-label\",\"evidence\":{\"label\":\"create\"}}]}]}");
        assertEquals(2, TriageApplyCommand.run(new String[]{"apply", "--input", result.toString(), "--repo", "acme/fail",
                "--approve-labels", "--api-base", api}, name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":1,\"proposals\":[{\"action\":\"add-label\",\"evidence\":{\"label\":\"boom\"}}]}]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":1,\"proposals\":[{\"action\":\"remove-label\",\"evidence\":{\"label\":\"boom\"}}]}]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));

        previous = TriageApplyCommand.HTTP;
        TriageApplyCommand.HTTP = request -> {
            throw new InterruptedException("stop");
        };
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[]}");
        // Empty plan still returns before HTTP.
        assertEquals(0, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        Files.writeString(result, "{\"schema_version\":\"aiv-triage-result/1\",\"decisions\":[{\"number\":1,\"proposals\":[{\"action\":\"add-label\",\"evidence\":{\"label\":\"x\"}}]}]}");
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));

        TriageApplyCommand.HTTP = request -> {
            throw new IOException("down");
        };
        assertEquals(2, TriageApplyCommand.run(apply(result, api), name -> "tok"));
        assertThrows(IllegalArgumentException.class, () -> TriageApplyCommand.plan("x"));
        assertEquals(0, TriageApplyCommand.plan(Map.of("schema_version", TriageCommand.RESULT_SCHEMA,
                "decisions", List.of(Map.of("number", 1L, "proposals", List.of())))).labels().size());
    }

    private static String[] apply(Path result, String api) {
        return new String[]{"apply", "--input", result.toString(), "--repo", "acme/widgets",
                "--approve-labels", "--api-base", api};
    }

}
