/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import com.sun.net.httpserver.HttpServer;
import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GithubPrDeterministicFindingsPublisherTest {

    @AfterEach
    void clear() {
        System.clearProperty(GithubPrDeterministicFindingsPublisher.API_BASE_PROPERTY);
    }

    private static AIVResult sample() {
        return new AIVResult(false, List.of(
                GateResult.pass("syntax"),
                GateResult.fail("invariant", "m", List.of(
                        Finding.atLine("invariant.merge-conflict", "b.py", 3, "conflict | marker\nsecond"),
                        Finding.atLine("invariant.placeholder", "a.py", 1, "placeholder"))),
                GateResult.advisory("duplication", "d", List.of(Finding.atLine("duplication.clone", "c.py", 9, "clone"))),
                GateResult.fail("security", "s", List.of(Finding.atLine("security.aws-key", "k.env", 2, "key")))));
    }

    @Test
    void selectAppliesGateAndRuleFiltersAndSortsDeterministically() {
        var all = GithubPrDeterministicFindingsPublisher.select(sample(), null, null);
        assertEquals(4, all.size());
        assertEquals("invariant", all.get(0).gateId());
        assertTrue(all.get(0).blocksCi());
        assertEquals("a.py", all.get(0).finding().getFilePath());
        assertEquals("b.py", all.get(1).finding().getFilePath());
        assertEquals("security", all.get(2).gateId());
        assertEquals("duplication", all.get(3).gateId());
        assertFalse(all.get(3).blocksCi());

        var onlySecurity = GithubPrDeterministicFindingsPublisher.select(sample(), List.of(" Security "), List.of());
        assertEquals(1, onlySecurity.size());
        assertTrue(onlySecurity.get(0).blocksCi());

        var family = GithubPrDeterministicFindingsPublisher.select(sample(), List.of(), List.of("invariant.*"));
        assertEquals(2, family.size());

        var exact = GithubPrDeterministicFindingsPublisher.select(sample(), List.of(), List.of("duplication.clone"));
        assertEquals(1, exact.size());

        assertTrue(GithubPrDeterministicFindingsPublisher.select(null, null, null).isEmpty());
        assertTrue(GithubPrDeterministicFindingsPublisher.select(sample(), List.of("nope"), null).isEmpty());
        assertTrue(GithubPrDeterministicFindingsPublisher.matches(List.of(), null));
        assertFalse(GithubPrDeterministicFindingsPublisher.matches(List.of("x"), null));
        assertTrue(GithubPrDeterministicFindingsPublisher.normalize(null).isEmpty());
        assertThrows(NullPointerException.class,
                () -> new GithubPrDeterministicFindingsPublisher.SelectedFinding(null, false, Finding.atLine("r", "f", 1, "m")));
    }

    @Test
    void selectCapsRepeatedAdvisoryFindingsAndRenderReportsHiddenDetails() {
        List<Finding> findings = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            findings.add(Finding.atLine("duplication.clone", "f" + i + ".py", i, "clone"));
        }
        AIVResult result = new AIVResult(false, List.of(
                GateResult.advisory("duplication", "d", findings),
                GateResult.fail("invariant", "m", findings)));
        var selected = GithubPrDeterministicFindingsPublisher.select(result, null, null);
        assertEquals(5, selected.stream().filter(s -> !s.blocksCi()).count());
        assertEquals(7, selected.stream().filter(GithubPrDeterministicFindingsPublisher.SelectedFinding::blocksCi).count());

        var review = new io.github.vaquarkhan.aiv.model.ReviewDisposition(
                "focused", io.github.vaquarkhan.aiv.model.ReviewDisposition.NORMAL_REVIEW,
                List.of(), "review the change", 2);
        String body = GithubPrDeterministicFindingsPublisher.renderBody(selected, List.of(), review);
        assertTrue(body.contains("**Hidden advisory detail:** 2 findings remain in JSON/SARIF"), body);
    }

    @Test
    void renderIsEvidenceOnlyAndEscapesTableCells() {
        String body = GithubPrDeterministicFindingsPublisher.render(
                GithubPrDeterministicFindingsPublisher.select(sample(), null, null));
        assertTrue(body.startsWith(GithubPrDeterministicFindingsPublisher.MARKER));
        assertTrue(body.contains("does **not** determine whether AI authored"));
        assertTrue(body.contains("| hard | `invariant.merge-conflict` | `b.py:3` | conflict \\| marker<br>second |"));
        assertTrue(body.contains("| advisory | `duplication.clone` |"));
        assertFalse(body.contains("Showing the first"));

        List<GithubPrDeterministicFindingsPublisher.SelectedFinding> many = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            many.add(new GithubPrDeterministicFindingsPublisher.SelectedFinding("g", true,
                    Finding.atLine("g.r", "f`" + i, i + 1, "m")));
        }
        String anchored = GithubPrDeterministicFindingsPublisher.render(many,
                List.of("[CONFIG-CHANGE] x", "[AUDIT] record #3 appended to a.log; chain head abc"));
        assertTrue(anchored.endsWith("\n_Audit anchor:_ `record #3 appended to a.log; chain head abc`\n"), anchored);
        assertEquals(GithubPrDeterministicFindingsPublisher.render(many),
                GithubPrDeterministicFindingsPublisher.render(many, List.of("[CONFIG-CHANGE] x")));
        String big = GithubPrDeterministicFindingsPublisher.render(many);
        assertTrue(big.contains("Showing the first 40 of 45 findings"));
        assertTrue(big.contains("`f'0:1`"));
        assertEquals("", GithubPrDeterministicFindingsPublisher.escapeCell(null));
        assertEquals("``", GithubPrDeterministicFindingsPublisher.code(null));
        assertEquals("a\\\\b\\\"\\n\\r\\t", GithubPrDeterministicFindingsPublisher.escapeJson("a\\b\"\n\r\t"));
        assertEquals("", GithubPrDeterministicFindingsPublisher.escapeJson(null));
    }

    @Test
    void renderLeadsWithShortSummaryAndCollapsesTheFindings() {
        String body = GithubPrDeterministicFindingsPublisher.render(
                GithubPrDeterministicFindingsPublisher.select(sample(), null, null));
        assertTrue(body.contains("## AIV deterministic findings\n\n**Blocked** by 3 hard findings in `invariant`, "
                + "`security`. 1 advisory finding in `duplication` need review under repository policy.\n\n"), body);
        assertTrue(body.contains("**Next step:** fix the hard findings and push again"), body);
        assertFalse(body.contains("Not checked"), body);
        int details = body.indexOf("<details>\n<summary>All 4 findings</summary>\n\n| Severity |");
        assertTrue(details > body.indexOf("**Next step:**"), body);
        assertTrue(body.indexOf("| hard |") > details, body);
        assertTrue(body.endsWith("\n</details>\n"), body);

        var advisoryOnly = GithubPrDeterministicFindingsPublisher.select(sample(), List.of("duplication"), null);
        String soft = GithubPrDeterministicFindingsPublisher.render(advisoryOnly);
        assertTrue(soft.contains("**Not blocked.** 1 advisory finding in `duplication`"), soft);
        assertTrue(soft.contains("**Next step:** review the advisory findings"), soft);
        assertTrue(soft.contains("<summary>All 1 finding</summary>"), soft);

        var hardOnly = GithubPrDeterministicFindingsPublisher.select(sample(), List.of("security"), null);
        String hard = GithubPrDeterministicFindingsPublisher.render(hardOnly);
        assertTrue(hard.contains("**Blocked** by 1 hard finding in `security`.\n\n"), hard);
    }

    @Test
    void renderNamesWhatWasNotCheckedInSummaryAndDetails() {
        List<io.github.vaquarkhan.aiv.model.NotChecked.Item> notChecked = new ArrayList<>();
        for (int i = 0; i < GithubPrDeterministicFindingsPublisher.MAX_NOT_CHECKED + 3; i++) {
            notChecked.add(new io.github.vaquarkhan.aiv.model.NotChecked.Item(
                    "syntax", "syntax.unverified", "web/f" + i + ".tsx", "a | b"));
        }
        String body = GithubPrDeterministicFindingsPublisher.render(
                GithubPrDeterministicFindingsPublisher.select(sample(), null, null),
                List.of("[AUDIT] head abc"), notChecked);
        assertTrue(body.contains("**Not checked:** 23 files unverified (syntax). Review these parts by hand; "
                + "a pass does not cover them.\n\n**Next step:**"), body);
        assertTrue(body.contains("\nNot checked:\n\n- syntax web/f0.tsx: a \\| b\n"), body);
        assertFalse(body.contains("web/f20.tsx"), body);
        assertTrue(body.contains("- ... 3 more in the JSON report\n\n</details>\n"), body);
        assertTrue(body.endsWith("\n_Audit anchor:_ `head abc`\n"), body);

        String few = GithubPrDeterministicFindingsPublisher.render(
                GithubPrDeterministicFindingsPublisher.select(sample(), null, null), List.of(), notChecked.subList(0, 1));
        assertFalse(few.contains("more in the JSON report"), few);
    }

    @Test
    void publishCreatesUpdatesAndDeletesMarkerComment() throws Exception {
        List<String> calls = new ArrayList<>();
        String[] listing = {"[]"};
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String key = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(key + (body.isEmpty() ? "" : " " + body.substring(0, Math.min(40, body.length()))));
            int code;
            String resp = "{}";
            if (key.startsWith("GET ")) {
                code = 200;
                resp = listing[0];
            } else if (key.startsWith("POST ")) {
                code = 201;
            } else if (key.startsWith("PATCH ")) {
                code = 200;
            } else {
                code = 204;
            }
            byte[] out = resp.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, code == 204 ? -1 : out.length);
            if (code != 204) {
                ex.getResponseBody().write(out);
            }
            ex.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Function<String, String> env = envWith(Map.of("AIV_GITHUB_FINDINGS_API_BASE", base + "/"));
            assertEquals(base, GithubPrDeterministicFindingsPublisher.apiBase(env));

            // 1) no existing comment, findings present -> create
            GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env);
            assertTrue(calls.get(0).startsWith("GET /repos/o/r/issues/12/comments"));
            assertTrue(calls.get(1).startsWith("POST /repos/o/r/issues/12/comments"));

            // 2) existing marker comment, findings present -> update
            listing[0] = "[{\"id\":5,\"body\":\"other\"},{\"id\":77,\"body\":\"" + GithubPrDeterministicFindingsPublisher.MARKER + " old\"}]";
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env);
            assertTrue(calls.get(1).startsWith("PATCH /repos/o/r/issues/comments/77"), calls.toString());

            // 3) existing marker comment, no findings -> delete
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(new AIVResult(true, List.of(GateResult.pass("syntax"))), null, null, env);
            assertEquals("DELETE /repos/o/r/issues/comments/77", calls.get(1));

            // 4) no existing comment, no findings -> only the GET
            listing[0] = "[]";
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(new AIVResult(true, List.of()), null, null, env);
            assertEquals(1, calls.size());

            // 5) malformed listing -> fail instead of posting a duplicate; marker comment without an id -> absent
            listing[0] = "[" + GithubPrDeterministicFindingsPublisher.MARKER + "]";
            calls.clear();
            IOException bad = assertThrows(IOException.class,
                    () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env));
            assertTrue(bad.getMessage().startsWith("GitHub issue comments response is not valid JSON"), bad.getMessage());
            assertEquals(1, calls.size());
            listing[0] = "[{\"body\":\"" + GithubPrDeterministicFindingsPublisher.MARKER + "\"}]";
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env);
            assertTrue(calls.get(1).startsWith("POST"));

            // system property override wins over env
            System.setProperty(GithubPrDeterministicFindingsPublisher.API_BASE_PROPERTY, base);
            assertEquals(base, GithubPrDeterministicFindingsPublisher.apiBase(k -> null));
        } finally {
            server.stop(0);
        }
    }

    /** One issue comment in the shape GitHub returns: id, then a user object with URL templates, then body. */
    private static String githubComment(long id, long userId, String body) {
        return "{\"url\":\"https://api.github.com/repos/o/r/issues/comments/" + id + "\","
                + "\"html_url\":\"https://github.com/o/r/pull/12#issuecomment-" + id + "\","
                + "\"issue_url\":\"https://api.github.com/repos/o/r/issues/12\",\"id\":" + id + ","
                + "\"node_id\":\"IC_x\",\"user\":{\"login\":\"github-actions[bot]\",\"id\":" + userId + ","
                + "\"following_url\":\"https://api.github.com/users/x/following{/other_user}\","
                + "\"gists_url\":\"https://api.github.com/users/x/gists{/gist_id}\","
                + "\"events_url\":\"https://api.github.com/users/x/events{/privacy}\",\"type\":\"Bot\"},"
                + "\"created_at\":\"2026-12-23T00:00:00Z\",\"updated_at\":\"2026-12-23T00:00:00Z\","
                + "\"body\":\"" + GithubPrDeterministicFindingsPublisher.escapeJson(body) + "\","
                + "\"author_association\":\"NONE\",\"reactions\":{\"total_count\":0}}";
    }

    private static String page(List<String> comments) {
        return "[" + String.join(",", comments) + "]";
    }

    @Test
    void publishUsesRealCommentIdsAcrossPagesAndRemovesDuplicates() throws Exception {
        List<String> calls = new ArrayList<>();
        Map<String, String> pages = new java.util.HashMap<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String query = ex.getRequestURI().getQuery() == null ? "" : ex.getRequestURI().getQuery();
            calls.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + (query.isEmpty() ? "" : "?" + query));
            int code = switch (ex.getRequestMethod()) {
                case "GET" -> 200;
                case "POST" -> 201;
                case "PATCH" -> 200;
                default -> 204;
            };
            String page = query.replaceAll(".*page=(\\d+)$", "$1");
            byte[] out = ("GET".equals(ex.getRequestMethod()) ? pages.getOrDefault(page, "[]") : "{}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, code == 204 ? -1 : out.length);
            if (code != 204) {
                ex.getResponseBody().write(out);
            }
            ex.close();
        });
        server.start();
        try {
            Function<String, String> env = envWith(Map.of("AIV_GITHUB_FINDINGS_API_BASE",
                    "http://127.0.0.1:" + server.getAddress().getPort()));
            String marker = GithubPrDeterministicFindingsPublisher.MARKER;

            // Real GitHub shape: the marker comment's id, not the author's user id, is patched.
            pages.put("1", page(List.of(githubComment(101, 41898282, "LGTM"),
                    githubComment(202, 41898282, marker + "\n## AIV deterministic findings"))));
            GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env);
            assertEquals(List.of("GET /repos/o/r/issues/12/comments?per_page=100&page=1",
                    "PATCH /repos/o/r/issues/comments/202"), calls);

            // The marker comment is on page 2 of a long thread; a quoted marker in a human comment is ignored.
            List<String> full = new ArrayList<>();
            for (int i = 0; i < GithubPrDeterministicFindingsPublisher.COMMENTS_PER_PAGE; i++) {
                full.add(githubComment(1000 + i, 7, i == 0 ? "quoting " + marker : "comment " + i));
            }
            pages.put("1", page(full));
            pages.put("2", page(List.of(githubComment(303, 41898282, marker + " old"),
                    githubComment(404, 41898282, marker + " duplicate"))));
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env);
            assertEquals(List.of("GET /repos/o/r/issues/12/comments?per_page=100&page=1",
                    "GET /repos/o/r/issues/12/comments?per_page=100&page=2",
                    "PATCH /repos/o/r/issues/comments/303",
                    "DELETE /repos/o/r/issues/comments/404"), calls);

            // Findings cleared: every marker comment is removed.
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(new AIVResult(true, List.of(GateResult.pass("syntax"))), null, null, env);
            assertEquals(List.of("DELETE /repos/o/r/issues/comments/303", "DELETE /repos/o/r/issues/comments/404"),
                    calls.subList(2, calls.size()));

            // Paging stops at the cap even if every page is full.
            for (int p = 1; p <= GithubPrDeterministicFindingsPublisher.MAX_COMMENT_PAGES + 1; p++) {
                pages.put(String.valueOf(p), page(full));
            }
            calls.clear();
            GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env);
            assertEquals(GithubPrDeterministicFindingsPublisher.MAX_COMMENT_PAGES,
                    calls.stream().filter(c -> c.startsWith("GET ")).count());
            assertTrue(calls.get(calls.size() - 1).startsWith("POST /repos/o/r/issues/12/comments"), calls.toString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void markerCommentIdsIgnoresNonObjectsAndNonNumericIds() throws Exception {
        String marker = GithubPrDeterministicFindingsPublisher.MARKER;
        List<Object> comments = GithubPrDeterministicFindingsPublisher.parseComments(
                "[1, {\"id\":\"9\",\"body\":\"" + marker + "\"}, {\"id\":8,\"body\":null}, {\"id\":7,\"body\":\"" + marker + "\"}]");
        assertEquals(List.of(7L), GithubPrDeterministicFindingsPublisher.markerCommentIds(comments));
        assertTrue(GithubPrDeterministicFindingsPublisher.parseComments("{}").isEmpty());
    }

    @Test
    void publishSurfacesHttpFailures() throws Exception {
        int[] status = {500};
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String m = ex.getRequestMethod();
            int code = "GET".equals(m) ? status[0] : ("POST".equals(m) ? status[1 % status.length] : status[0]);
            byte[] out = ("GET".equals(m) && code == 200 ? "[{\"id\":9,\"body\":\"" + GithubPrDeterministicFindingsPublisher.MARKER + "\"}]" : "err")
                    .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        try {
            Function<String, String> env = envWith(Map.of("AIV_GITHUB_FINDINGS_API_BASE",
                    "http://127.0.0.1:" + server.getAddress().getPort()));
            // GET fails
            assertThrows(IOException.class, () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env));
            // GET ok with marker, PATCH returns 500 -> IOException ; DELETE returns 500 -> IOException
            status[0] = 200;
            HttpServer s2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            int[] mode = {0};
            s2.createContext("/", ex -> {
                ex.getRequestBody().readAllBytes();
                String m = ex.getRequestMethod();
                int code;
                String body;
                if ("GET".equals(m)) {
                    code = 200;
                    body = mode[0] == 2 ? "[]" : "[{\"id\":9,\"body\":\"" + GithubPrDeterministicFindingsPublisher.MARKER + "\"}]";
                } else {
                    code = 500;
                    body = "err";
                }
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(code, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            s2.start();
            try {
                Function<String, String> env2 = envWith(Map.of("AIV_GITHUB_FINDINGS_API_BASE",
                        "http://127.0.0.1:" + s2.getAddress().getPort()));
                assertThrows(IOException.class, () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env2));
                assertThrows(IOException.class, () -> GithubPrDeterministicFindingsPublisher.publish(
                        new AIVResult(true, List.of()), null, null, env2));
                mode[0] = 2;
                assertThrows(IOException.class, () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, env2));
            } finally {
                s2.stop(0);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void publishValidatesEnvironment() {
        assertThrows(IllegalStateException.class, () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null, k -> null));
        assertThrows(IllegalStateException.class, () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null,
                envWith(Map.of("GITHUB_REPOSITORY", "norepo"))));
        assertThrows(IllegalStateException.class, () -> GithubPrDeterministicFindingsPublisher.publish(sample(), null, null,
                envWith(Map.of("AIV_GITHUB_PR_NUMBER", ""))));
        assertEquals("https://api.github.com", GithubPrDeterministicFindingsPublisher.apiBase(k -> null));
    }

    private static Function<String, String> envWith(Map<String, String> overrides) {
        return key -> {
            if (overrides.containsKey(key)) {
                return overrides.get(key);
            }
            switch (key) {
                case "GITHUB_TOKEN":
                    return "t";
                case "GITHUB_REPOSITORY":
                    return "o/r";
                case "AIV_GITHUB_PR_NUMBER":
                    return "12";
                default:
                    return null;
            }
        };
    }
}
