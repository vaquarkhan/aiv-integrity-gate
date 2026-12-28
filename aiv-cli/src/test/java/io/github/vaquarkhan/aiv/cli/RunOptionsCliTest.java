/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Queue facts, the run budget, the disposition label and fork-safe publication, through the command line. */
class RunOptionsCliTest {

    private static Path change(Path dir, String content) throws IOException {
        Path json = dir.resolve("proposed.json");
        Files.writeString(json, "{\"files\":[{\"path\":\"src/main/java/A.java\",\"changeType\":\"ADDED\",\"content\":\""
                + content + "\"}]}", StandardCharsets.UTF_8);
        return json;
    }

    @Test
    void prFactsRouteToTriagePolicyAndTheBudgetOptionIsAccepted(@TempDir Path dir) throws Exception {
        Path json = change(dir, "class A {}\\n");
        Files.writeString(dir.resolve("facts.json"),
                "{\"pr\": 9, \"matches\": [{\"number\": 40, \"score\": 0.93, \"reasons\": [\"shares 1 of 1 changed files\"], \"flag\": true}]}",
                StandardCharsets.UTF_8);
        Path report = dir.resolve("aiv-report.json");
        assertEquals(0, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(), "--quiet",
                "--pr-facts", "facts.json", "--max-seconds", "300", "--output-json", report.toString()}));
        String r = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(r.contains("TRIAGE_POLICY"), r);
        assertTrue(r.contains("possible duplicate of #40 (jinx, score 0.93): shares 1 of 1 changed files"), r);

        assertNotEquals(0, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(), "--quiet",
                "--max-seconds", "soon"}), "a budget that is not a number is a usage error, not a silent default");
    }

    @Test
    void dispositionLabelAndJobSummaryArePublished(@TempDir Path dir) throws Exception {
        Path json = change(dir, "class A {}\\n");
        Path summary = dir.resolve("summary.md");
        List<String> calls = new CopyOnWriteArrayList<>();
        HttpServer server = server(calls, 200);
        var previous = Main.GITHUB_ENV;
        try {
            Map<String, String> env = env(server, summary);
            Main.GITHUB_ENV = env::get;
            assertEquals(0, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(), "--quiet",
                    "--label-review-disposition"}));
            assertTrue(calls.contains("POST /repos/o/r/issues/5/labels"), calls.toString());
            assertTrue(Files.readString(summary).contains("`NORMAL_REVIEW`"));
        } finally {
            Main.GITHUB_ENV = previous;
            server.stop(0);
        }
    }

    @Test
    void aReadOnlyTokenDoesNotFailTheRun(@TempDir Path dir) throws Exception {
        Path json = change(dir, "class A {\\n");
        Path summary = dir.resolve("summary.md");
        List<String> calls = new CopyOnWriteArrayList<>();
        HttpServer server = server(calls, 403);
        var previous = Main.GITHUB_ENV;
        try {
            Map<String, String> env = env(server, summary);
            Main.GITHUB_ENV = env::get;
            assertEquals(1, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(), "--quiet",
                    "--label-review-disposition"}), "the verdict (a syntax error blocks) is unchanged by the 403");
            assertFalse(calls.isEmpty());
            String ticket = Files.readString(summary);
            assertTrue(ticket.contains("`RETURN_TO_AUTHOR`"), ticket);
            assertTrue(ticket.contains("syntax.parse"), ticket);
        } finally {
            Main.GITHUB_ENV = previous;
            server.stop(0);
        }
    }

    private static Map<String, String> env(HttpServer server, Path summary) {
        Map<String, String> env = new HashMap<>();
        env.put("GITHUB_TOKEN", "t");
        env.put("GITHUB_REPOSITORY", "o/r");
        env.put("AIV_GITHUB_PR_NUMBER", "5");
        env.put("AIV_GITHUB_API_BASE", "http://127.0.0.1:" + server.getAddress().getPort());
        env.put("GITHUB_STEP_SUMMARY", summary.toString());
        return env;
    }

    /** Fake labels API: lists no labels, and answers writes with {@code writeStatus}. */
    private static HttpServer server(List<String> calls, int writeStatus) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String key = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            calls.add(key);
            byte[] body = (writeStatus == 403 ? "Resource not accessible by integration"
                    : key.equals("GET /repos/o/r/issues/5/labels") ? "[]" : "{}").getBytes(StandardCharsets.UTF_8);
            int code = writeStatus != 200 ? writeStatus : key.startsWith("GET /repos/o/r/labels/") ? 404
                    : key.equals("POST /repos/o/r/labels") ? 201 : 200;
            ex.sendResponseHeaders(code, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        return server;
    }
}
