/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GithubSkipLabelTest {

    @TempDir
    Path tmp;

    private HttpServer server;

    @AfterEach
    void stop() {
        System.clearProperty(GithubPrLabelPublisher.LABELS_API_BASE_PROPERTY);
        if (server != null) {
            server.stop(0);
        }
    }

    private static String payload(String action, String actionLabel, String sender, String... labels) {
        StringJoiner names = new StringJoiner(",");
        for (String l : labels) {
            names.add("{\"name\":\"" + l + "\"}");
        }
        return "{\"action\":\"" + action + "\","
                + (actionLabel == null ? "" : "\"label\":{\"name\":\"" + actionLabel + "\"},")
                + "\"sender\":{\"login\":\"" + sender + "\"},"
                + "\"pull_request\":{\"number\":42,\"head\":{\"sha\":\"abc123\"},\"labels\":[" + names + "]}}";
    }

    private Function<String, String> env(String eventName, String payloadJson) throws IOException {
        Map<String, String> m = new HashMap<>();
        m.put("GITHUB_EVENT_NAME", eventName);
        m.put("GITHUB_TOKEN", "tok");
        m.put("GITHUB_REPOSITORY", "o/r");
        if (payloadJson != null) {
            Path p = tmp.resolve("event.json");
            Files.writeString(p, payloadJson, StandardCharsets.UTF_8);
            m.put("GITHUB_EVENT_PATH", p.toString());
        }
        return m::get;
    }

    /** Serves the permission endpoint and the issue events endpoint (page n from {@code pages[n-1]}). */
    private void serve(int permissionStatus, String permissionBody, String... pages) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/repos/o/r/collaborators/", exchange -> {
            byte[] body = permissionBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(permissionStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/repos/o/r/issues/42/events", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            int page = Integer.parseInt(query.substring(query.indexOf("page=", query.indexOf("per_page") + 8) + 5));
            byte[] body = (page <= pages.length ? pages[page - 1] : "[]").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        System.setProperty(GithubPrLabelPublisher.LABELS_API_BASE_PROPERTY,
                "http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static String labeledEvent(String label, String actor) {
        return "{\"event\":\"labeled\",\"label\":{\"name\":\"" + label + "\"},\"actor\":{\"login\":\"" + actor + "\"}}";
    }

    @Test
    void labeledPayloadByMaintainerSkipsWithReceipt() throws Exception {
        serve(200, "{\"permission\":\"admin\",\"role_name\":\"maintain\"}");
        var d = GithubSkipLabel.evaluate(" aiv:skip ", env("pull_request",
                payload("labeled", "aiv:skip", "alice", "bug", "aiv:skip")));
        assertTrue(d.skip());
        assertTrue(d.labelPresent());
        assertEquals("alice", d.actor());
        assertEquals("maintain", d.actorRole());
        Map<String, Object> r = d.receipt("2026-12-23T00:00:00Z");
        assertEquals("skipped", r.get("verdict"));
        assertEquals("maintainer-label", r.get("reason"));
        assertEquals("aiv:skip", r.get("label"));
        assertEquals(42L, r.get("pull_request"));
        assertEquals("abc123", r.get("head_sha"));
        assertEquals("alice", r.get("actor"));
        assertEquals("labeled", r.get("event_action"));
        assertEquals("2026-12-23T00:00:00Z", r.get("timestamp"));
        assertEquals("[SKIPPED-BY-LABEL] AIV did not evaluate pull request #42 at abc123: label 'aiv:skip' was "
                + "applied by @alice (maintain).", d.describe());
    }

    @Test
    void pullRequestTargetIsAcceptedAndPermissionUsedWhenRoleNameMissing() throws Exception {
        serve(200, "{\"permission\":\"write\",\"role_name\":\"\"}");
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request_target",
                payload("labeled", "aiv:skip", "bob", "aiv:skip")));
        assertTrue(d.skip());
        assertEquals("write", d.actorRole());
    }

    @Test
    void synchronizeLooksUpTheLatestLabelerAcrossPages() throws Exception {
        StringJoiner page1 = new StringJoiner(",", "[", "]");
        for (int i = 0; i < GithubSkipLabel.EVENTS_PER_PAGE; i++) {
            page1.add("{\"event\":\"commented\"}");
        }
        String page2 = "[" + labeledEvent("aiv:skip", "first") + "," + labeledEvent("other", "x") + ","
                + labeledEvent("aiv:skip", "second") + "]";
        serve(200, "{\"permission\":\"read\",\"role_name\":\"triage\"}", page1.toString(), page2);
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("synchronize", null, "pusher", "aiv:skip")));
        assertTrue(d.skip());
        assertEquals("second", d.actor());
        assertEquals("triage", d.actorRole());
    }

    @Test
    void labeledEventForAnotherLabelLooksUpTheSkipLabeler() throws Exception {
        serve(200, "{\"role_name\":\"admin\"}", "[" + labeledEvent("aiv:skip", "carol") + "]");
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request",
                payload("labeled", "docs", "dave", "docs", "aiv:skip")));
        assertTrue(d.skip());
        assertEquals("carol", d.actor());
    }

    @Test
    void readRoleIsRefusedAndReported() throws Exception {
        serve(200, "{\"permission\":\"read\",\"role_name\":\"read\"}");
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("labeled", "aiv:skip", "eve", "aiv:skip")));
        assertFalse(d.skip());
        assertTrue(d.labelPresent());
        assertEquals("read", d.actorRole());
        assertEquals("[SKIP-LABEL-REFUSED] label 'aiv:skip' is on the pull request but did not skip AIV: @eve has role "
                + "'read'; triage, write, maintain or admin is required. AIV evaluated the change normally.", d.describe());
        assertEquals("evaluated", d.receipt("t").get("verdict"));
    }

    @Test
    void unknownLabelerIsRefused() throws Exception {
        serve(200, "{}", "[]");
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("reopened", null, "x", "aiv:skip")));
        assertFalse(d.skip());
        assertTrue(d.labelPresent());
        assertEquals("could not find who applied the label", d.reason());
    }

    @Test
    void permissionApiErrorRefuses() throws Exception {
        serve(404, "{\"message\":\"Not Found\"}");
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("labeled", "aiv:skip", "zed", "aiv:skip")));
        assertFalse(d.skip());
        assertEquals("GitHub API: HTTP 404 from /repos/o/r/collaborators/zed/permission", d.reason());
        assertEquals("zed", d.actor());
    }

    @Test
    void nonJsonApiResponseRefuses() throws Exception {
        serve(200, "<html>");
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("labeled", "aiv:skip", "zed", "aiv:skip")));
        assertFalse(d.skip());
        assertTrue(d.reason().startsWith("GitHub API: Invalid JSON"));
    }

    @Test
    void interruptRefuses() throws Exception {
        serve(200, "{\"role_name\":\"admin\"}");
        Thread.currentThread().interrupt();
        try {
            var d = GithubSkipLabel.evaluate("aiv:skip",
                    env("pull_request", payload("labeled", "aiv:skip", "zed", "aiv:skip")));
            assertFalse(d.skip());
            assertEquals("interrupted while verifying the label", d.reason());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void labelMatchingIsExact() throws Exception {
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("labeled", "AIV:SKIP", "a", "AIV:SKIP")));
        assertFalse(d.skip());
        assertFalse(d.labelPresent());
        assertEquals("label 'aiv:skip' is not on the pull request", d.reason());
    }

    @Test
    void removedLabelRunsAivNormally() throws Exception {
        var d = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", payload("unlabeled", "aiv:skip", "a", "bug")));
        assertFalse(d.skip());
        assertFalse(d.labelPresent());
    }

    @Test
    void nonPullRequestEventsNeverSkip() throws Exception {
        assertEquals("not a pull_request event (push)",
                GithubSkipLabel.evaluate("aiv:skip", env("push", payload("labeled", "aiv:skip", "a", "aiv:skip"))).reason());
        assertEquals("not a pull_request event (null)",
                GithubSkipLabel.evaluate("aiv:skip", env(" ", null)).reason());
    }

    @Test
    void blankLabelIsNotConfigured() throws Exception {
        assertEquals("skip-label is not configured", GithubSkipLabel.evaluate(null, env("pull_request", null)).reason());
        assertEquals("skip-label is not configured", GithubSkipLabel.evaluate("  ", env("pull_request", null)).reason());
    }

    @Test
    void missingOrMalformedPayloadRefuses() throws Exception {
        assertEquals("GITHUB_EVENT_PATH is not set", GithubSkipLabel.evaluate("aiv:skip", env("pull_request", null)).reason());
        assertTrue(GithubSkipLabel.evaluate("aiv:skip", env("pull_request", "{not json"))
                .reason().startsWith("event payload is unreadable (Invalid JSON"));
        Map<String, String> missingFile = new HashMap<>(Map.of("GITHUB_EVENT_NAME", "pull_request",
                "GITHUB_EVENT_PATH", tmp.resolve("absent.json").toString()));
        assertTrue(GithubSkipLabel.evaluate("aiv:skip", missingFile::get).reason().startsWith("event payload is unreadable"));
        var noNumber = GithubSkipLabel.evaluate("aiv:skip", env("pull_request",
                "{\"action\":\"labeled\",\"pull_request\":{\"head\":{\"sha\":\"s\"},\"labels\":[{\"name\":\"aiv:skip\"}]}}"));
        assertEquals("event payload has no pull_request number and head sha", noNumber.reason());
        var noSha = GithubSkipLabel.evaluate("aiv:skip", env("pull_request", "{\"pull_request\":{\"number\":1}}"));
        assertFalse(noSha.skip());
    }

    @Test
    void missingTokenOrRepositoryRefusesWithLabelPresent() throws Exception {
        Path p = tmp.resolve("e.json");
        Files.writeString(p, payload("labeled", "aiv:skip", "a", "aiv:skip"), StandardCharsets.UTF_8);
        Map<String, String> noToken = new HashMap<>(Map.of("GITHUB_EVENT_NAME", "pull_request",
                "GITHUB_EVENT_PATH", p.toString(), "GITHUB_REPOSITORY", "o/r"));
        var d = GithubSkipLabel.evaluate("aiv:skip", noToken::get);
        assertFalse(d.skip());
        assertTrue(d.labelPresent());
        assertTrue(d.reason().startsWith("GITHUB_TOKEN and GITHUB_REPOSITORY"));
        Map<String, String> badRepo = new HashMap<>(noToken);
        badRepo.put("GITHUB_TOKEN", "t");
        badRepo.put("GITHUB_REPOSITORY", "norepo");
        assertFalse(GithubSkipLabel.evaluate("aiv:skip", badRepo::get).skip());
    }
}
