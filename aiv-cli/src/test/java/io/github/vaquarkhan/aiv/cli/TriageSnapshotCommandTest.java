/*
 * Copyright 2026 Viquar Khan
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
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** @author Viquar Khan */
class TriageSnapshotCommandTest {

    private HttpServer server;
    private TriageSnapshotCommand.Http previousHttp;

    @AfterEach
    void stop() {
        if (previousHttp != null) {
            TriageSnapshotCommand.HTTP = previousHttp;
            previousHttp = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        Main.GITHUB_ENV = System::getenv;
    }

    @Test
    void snapshotWritesReplayableFactsAndNeverPublishes(@TempDir Path dir) throws Exception {
        startGithub(false);
        Path out = dir.resolve("out/snap.json");
        Main.GITHUB_ENV = env(Map.of("GITHUB_TOKEN", "tok"));
        assertEquals(0, Main.run(new String[]{
                "triage", "snapshot", "--repo", "acme/widgets", "--output", out.toString(),
                "--api-base", base(), "--as-of", "2026-10-24T00:00:00Z", "--accepted-label", "accepted",
                "--state", "open", "--limit", "10", "--token-env", "GITHUB_TOKEN"}));
        @SuppressWarnings("unchecked")
        Map<String, Object> snap = (Map<String, Object>) JsonLite.parse(Files.readString(out));
        assertEquals("aiv-triage-snapshot/1", snap.get("schema_version"));
        List<?> prs = (List<?>) snap.get("pull_requests");
        assertEquals(1, prs.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> pr = (Map<String, Object>) prs.get(0);
        assertEquals(7L, ((Number) pr.get("number")).longValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> issue = (Map<String, Object>) pr.get("issue");
        assertEquals(true, issue.get("linked"));
        assertEquals(true, issue.get("accepted"));
        @SuppressWarnings("unchecked")
        Map<String, Object> author = (Map<String, Object>) pr.get("author");
        assertEquals(1L, ((Number) author.get("open_prs")).longValue());
        assertEquals(1L, ((Number) author.get("failing_open_prs")).longValue());
        assertEquals(3L, ((Number) author.get("prior_merged_prs")).longValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> checks = (Map<String, Object>) pr.get("checks");
        assertEquals(1L, ((Number) checks.get("observed_failed")).longValue());
        assertEquals(1L, ((Number) checks.get("observed_pending")).longValue());
        assertFalse(checks.containsKey("required_failed"), "snapshot does not read branch protection");
        Path policy = dir.resolve("policy.yaml");
        Files.writeString(policy, """
                schema_version: aiv-triage-policy/1
                name: t
                labels: { ready: ready, needs_permission: perm, ci_safety: ci }
                thresholds:
                  external_associations: [CONTRIBUTOR]
                  newcomer_prior_merged_prs: 0
                  newcomer_large_change_lines: 500
                  max_open_prs: 5
                  max_failing_open_prs: 3
                  stale_draft_days: 7
                  behind_base_commits: 100
                rules:
                  - { id: draft-required-ci-failure, enabled: true }
                """);
        Path json = dir.resolve("result.json");
        Path md = dir.resolve("result.md");
        assertEquals(0, Main.run(new String[]{"triage", "replay", "--input", out.toString(), "--policy", policy.toString(),
                "--output-json", json.toString(), "--output-markdown", md.toString()}));
        String replay = Files.readString(json);
        assertTrue(replay.contains("checks.observed_failed"), replay);
        assertTrue(replay.contains("branch protection was not read"), replay);
        assertFalse(replay.contains("checks.required_failed"), replay);
    }

    @Test
    void closedStateOmitsOpenCountsAndUsesStatusFallback(@TempDir Path dir) throws Exception {
        startGithub(true);
        Path out = dir.resolve("snap.json");
        Main.GITHUB_ENV = env(Map.of("TOKEN", "tok"));
        assertEquals(0, TriageSnapshotCommand.run(new String[]{
                "snapshot", "--repo", "acme/widgets", "--output", out.toString(), "--api-base", base() + "/",
                "--as-of", "2026-10-24T12:00:00+00:00".replace("+00:00", "Z"), "--state", "closed",
                "--token-env", "TOKEN"}, Main.GITHUB_ENV));
        @SuppressWarnings("unchecked")
        Map<String, Object> snap = (Map<String, Object>) JsonLite.parse(Files.readString(out));
        @SuppressWarnings("unchecked")
        Map<String, Object> author = (Map<String, Object>) ((Map<?, ?>) ((List<?>) snap.get("pull_requests")).get(0)).get("author");
        assertFalse(author.containsKey("open_prs"));
        @SuppressWarnings("unchecked")
        Map<String, Object> issue = (Map<String, Object>) ((Map<?, ?>) ((List<?>) snap.get("pull_requests")).get(0)).get("issue");
        assertFalse(issue.containsKey("accepted"));
    }

    @Test
    void argumentAndHttpFailuresReturnTwo(@TempDir Path dir) throws Exception {
        assertEquals(2, TriageCommand.run(new String[]{"snapshot"}));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "noslash", "--output",
                dir.resolve("x.json").toString()}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "a/b/c", "--output",
                dir.resolve("x.json").toString()}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "a/", "--output",
                dir.resolve("x.json").toString()}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--state", "draft"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--limit", "0"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--limit", "nope"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--as-of", "yesterday"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--repo", "acme/other"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets"},
                env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--unknown", "x"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString()}, env(Map.of())));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString()}, env(Map.of("GITHUB_TOKEN", "  "))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"replay"}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "  ", "--output",
                dir.resolve("x.json").toString()}, env(Map.of("GITHUB_TOKEN", "t"))));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--limit"}, env(Map.of("GITHUB_TOKEN", "t"))));
        startGithub(false);
        Files.createDirectories(dir.resolve("as-dir.json"));
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("as-dir.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);
        server = null;
        startFailing();
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        previousHttp = TriageSnapshotCommand.HTTP;
        TriageSnapshotCommand.HTTP = request -> {
            throw new InterruptedException("stop");
        };
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("x.json").toString()}, env(Map.of("GITHUB_TOKEN", "t"))));
        TriageSnapshotCommand.HTTP = previousHttp;
        previousHttp = null;
    }

    @Test
    void helpersCoverIssueCiAndTimestamps() {
        assertEquals(12L, TriageSnapshotCommand.firstIssue("Fixes #12"));
        assertEquals(9L, TriageSnapshotCommand.firstIssue("see https://github.com/acme/widgets/issues/9"));
        assertEquals(3L, TriageSnapshotCommand.firstIssue("related #3"));
        assertEquals(8L, TriageSnapshotCommand.firstIssue("see discussion #8"));
        assertNull(TriageSnapshotCommand.firstIssue("no issue"));
        assertNull(TriageSnapshotCommand.firstIssue(null));
        assertTrue(TriageSnapshotCommand.ciDefinition(".github/workflows/ci.yml"));
        assertTrue(TriageSnapshotCommand.ciDefinition(".circleci/config.yml"));
        assertTrue(TriageSnapshotCommand.ciDefinition(".buildkite/pipeline.yml"));
        assertTrue(TriageSnapshotCommand.ciDefinition("Jenkinsfile"));
        assertTrue(TriageSnapshotCommand.ciDefinition(".gitlab-ci.yml"));
        assertTrue(TriageSnapshotCommand.ciDefinition("ci/.gitlab-ci.yml"));
        assertFalse(TriageSnapshotCommand.ciDefinition("src/a.py"));
        assertFalse(TriageSnapshotCommand.ciDefinition(null));
    }

    @Test
    void emptyListAndMalformedPayloads(@TempDir Path dir) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            if (exchange.getRequestURI().getPath().contains("/pulls") && exchange.getRequestURI().getQuery() != null
                    && exchange.getRequestURI().getQuery().contains("page=")) {
                write(exchange, 200, body);
            } else {
                write(exchange, 200, "{}".getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        Path out = dir.resolve("empty.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base(), "--as-of", "2026-10-24T00:00:00Z", "--state", "all",
                "--limit", "5"}, env(Map.of("GITHUB_TOKEN", "t"))));
        Path policy = dir.resolve("empty-policy.yaml");
        Files.writeString(policy, """
                schema_version: aiv-triage-policy/1
                name: t
                labels: { ready: ready, needs_permission: perm, ci_safety: ci }
                thresholds:
                  external_associations: [CONTRIBUTOR]
                  newcomer_prior_merged_prs: 0
                  newcomer_large_change_lines: 500
                  max_open_prs: 5
                  max_failing_open_prs: 3
                  stale_draft_days: 7
                  behind_base_commits: 100
                rules:
                  - { id: draft-required-ci-failure, enabled: true }
                """);
        assertEquals(0, Main.run(new String[]{"triage", "replay", "--input", out.toString(), "--policy", policy.toString(),
                "--output-json", dir.resolve("empty-result.json").toString(),
                "--output-markdown", dir.resolve("empty-result.md").toString()}));
        server.stop(0);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> write(exchange, 200, "{\"not\":\"array\"}".getBytes(StandardCharsets.UTF_8)));
        server.start();
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("bad.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
    }

    @Test
    void omittedAndFailedFactsStayUnavailable(@TempDir Path dir) throws Exception {
        startGithubGaps("passing");
        Path out = dir.resolve("pass.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base(), "--accepted-label", "accepted"}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> pr = (Map<String, Object>) ((List<?>) ((Map<?, ?>) JsonLite.parse(Files.readString(out))).get("pull_requests")).get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> author = (Map<String, Object>) pr.get("author");
        assertEquals(0L, ((Number) author.get("failing_open_prs")).longValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> issue = (Map<String, Object>) pr.get("issue");
        assertEquals(false, issue.get("linked"));
        assertEquals(false, issue.get("accepted"));
        server.stop(0);

        startGithubGaps("unaccepted");
        out = dir.resolve("unaccepted.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base(), "--accepted-label", "accepted"}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> unacceptedIssue = (Map<String, Object>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("issue");
        assertEquals(true, unacceptedIssue.get("linked"));
        assertEquals(false, unacceptedIssue.get("accepted"));
        server.stop(0);

        startGithubGaps("unreadable-issue");
        out = dir.resolve("missing-issue.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base(), "--accepted-label", "accepted"}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> missingIssue = (Map<String, Object>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("issue");
        assertEquals(true, missingIssue.get("linked"));
        assertFalse(missingIssue.containsKey("accepted"));
        server.stop(0);

        startGithubGaps("sparse");
        out = dir.resolve("sparse.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> sparse = (Map<String, Object>) ((List<?>) ((Map<?, ?>) JsonLite.parse(Files.readString(out))).get("pull_requests")).get(0);
        assertEquals("1970-01-01T00:00:00Z", sparse.get("created_at"));
        @SuppressWarnings("unchecked")
        Map<String, Object> checks = (Map<String, Object>) sparse.get("checks");
        assertFalse(checks.containsKey("conflicts"));
        assertFalse(checks.containsKey("required_failed"));
        @SuppressWarnings("unchecked")
        Map<String, Object> branch = (Map<String, Object>) sparse.get("branch");
        assertFalse(branch.containsKey("commits_behind_base"));
        server.stop(0);

        startGithubGaps("offset");
        out = dir.resolve("offset.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("instant-only");
        out = dir.resolve("instant-only.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> instantOnly = (Map<String, Object>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0);
        assertEquals("2026-10-24T00:00:00Z", instantOnly.get("created_at"));
        server.stop(0);

        startGithubGaps("compare-fail");
        out = dir.resolve("compare-fail.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> compareFailBranch = (Map<String, Object>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("branch");
        assertFalse(compareFailBranch.containsKey("commits_behind_base"));
        server.stop(0);

        startGithubGaps("status-shape");
        out = dir.resolve("status-shape.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("status-fail");
        out = dir.resolve("status-fail.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("empty-body");
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("empty-body.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("files-object");
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("files-object.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("pull-array");
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("pull-array.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("bad-number");
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("bad-number.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("bad-time");
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("bad-time.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("limit-page");
        out = dir.resolve("limit.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base(), "--limit", "1"}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        List<?> limited = (List<?>) ((Map<?, ?>) JsonLite.parse(Files.readString(out))).get("pull_requests");
        assertEquals(1, limited.size());
        Map<?, ?> limitedAuthor = (Map<?, ?>) ((Map<?, ?>) limited.get(0)).get("author");
        assertFalse(limitedAuthor.containsKey("open_prs"), "a capture cut off at --limit has no repository-wide counts");
        assertFalse(limitedAuthor.containsKey("failing_open_prs"));
        server.stop(0);

        startGithubGaps("full-runs-passing");
        out = dir.resolve("full-runs-passing.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        Map<?, ?> fullPassing = (Map<?, ?>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("checks");
        assertFalse(fullPassing.containsKey("observed_failed"), "a full page of passing runs does not prove zero failures");
        assertFalse(fullPassing.containsKey("observed_pending"));
        server.stop(0);

        startGithubGaps("full-runs-failing");
        out = dir.resolve("full-runs-failing.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        Map<?, ?> fullFailing = (Map<?, ?>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("checks");
        assertEquals(1L, ((Number) fullFailing.get("observed_failed")).longValue());
        assertFalse(fullFailing.containsKey("observed_pending"));
        server.stop(0);

        startGithubGaps("hundred");
        out = dir.resolve("hundred.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base(), "--limit", "100"}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        List<?> hundred = (List<?>) ((Map<?, ?>) JsonLite.parse(Files.readString(out))).get("pull_requests");
        assertEquals(100, hundred.size());
        server.stop(0);

        startGithubGaps("files-hundred");
        out = dir.resolve("files-hundred.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("files-overflow");
        assertEquals(2, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                dir.resolve("files-overflow.json").toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        server.stop(0);

        startGithubGaps("search-fail");
        out = dir.resolve("search-fail.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> searchFailAuthor = (Map<String, Object>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("author");
        assertFalse(searchFailAuthor.containsKey("prior_merged_prs"));
        server.stop(0);

        startGithubGaps("search-shape");
        out = dir.resolve("search-shape.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> searchShapeAuthor = (Map<String, Object>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) JsonLite.parse(
                Files.readString(out))).get("pull_requests")).get(0)).get("author");
        assertFalse(searchShapeAuthor.containsKey("prior_merged_prs"));
        server.stop(0);

        startGithubGaps("search-fail-two");
        out = dir.resolve("search-fail-two.json");
        assertEquals(0, TriageSnapshotCommand.run(new String[]{"snapshot", "--repo", "acme/widgets", "--output",
                out.toString(), "--api-base", base()}, env(Map.of("GITHUB_TOKEN", "t"))));
        @SuppressWarnings("unchecked")
        List<?> two = (List<?>) ((Map<?, ?>) JsonLite.parse(Files.readString(out))).get("pull_requests");
        assertEquals(2, two.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> secondAuthor = (Map<String, Object>) ((Map<?, ?>) two.get(1)).get("author");
        assertFalse(secondAuthor.containsKey("prior_merged_prs"));
    }

    private void startGithub(boolean closed) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getQuery() == null ? "" : exchange.getRequestURI().getQuery();
            String json;
            if (path.endsWith("/pulls") && query.contains("page=")) {
                json = "[{\"number\":7}]";
            } else if (path.endsWith("/pulls/7/files")) {
                json = "[{\"filename\":\".github/workflows/ci.yml\"},{\"filename\":\"src/a.py\"}]";
            } else if (path.endsWith("/pulls/7")) {
                json = "{"
                        + "\"number\":7,\"title\":\"Fix retry\",\"body\":\"Fixes #12\","
                        + "\"created_at\":\"2026-10-23T09:00:00Z\",\"updated_at\":\"2026-10-23T10:00:00+00:00\","
                        + "\"draft\":false,\"state\":\"" + (closed ? "closed" : "open") + "\","
                        + "\"labels\":[{\"name\":\"bug\"},\"plain\"],"
                        + "\"user\":{\"login\":\"dev\"},\"author_association\":\"CONTRIBUTOR\","
                        + "\"mergeable\":false,\"additions\":4,\"deletions\":2,"
                        + "\"head\":{\"sha\":\"abc\"},\"base\":{\"ref\":\"main\"}}";
            } else if (path.contains("/compare/")) {
                json = "{\"behind_by\":3}";
            } else if (path.contains("/check-runs")) {
                json = closed ? "{\"check_runs\":[]}"
                        : "{\"check_runs\":[{\"status\":\"completed\",\"conclusion\":\"failure\"},"
                        + "{\"status\":\"in_progress\",\"conclusion\":null}]}";
            } else if (path.endsWith("/status")) {
                json = "{\"statuses\":[{\"state\":\"failure\"},{\"state\":\"pending\"}]}";
            } else if (path.endsWith("/issues/12")) {
                json = "{\"labels\":[{\"name\":\"accepted\"}]}";
            } else if (path.endsWith("/search/issues")) {
                json = "{\"total_count\":3,\"items\":[]}";
            } else {
                write(exchange, 404, "{\"message\":\"no\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            write(exchange, 200, json.getBytes(StandardCharsets.UTF_8));
        });
        server.start();
    }

    private void startGithubGaps(String mode) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getQuery() == null ? "" : exchange.getRequestURI().getQuery();
            if ("empty-body".equals(mode)) {
                write(exchange, 200, new byte[0]);
                return;
            }
            String json;
            if (path.endsWith("/pulls") && query.contains("page=")) {
                if ("hundred".equals(mode)) {
                    if (query.contains("page=2")) {
                        json = "[]";
                    } else {
                        StringBuilder sb = new StringBuilder("[");
                        for (int i = 1; i <= 100; i++) {
                            if (i > 1) {
                                sb.append(',');
                            }
                            sb.append("{\"number\":").append(i).append('}');
                        }
                        json = sb.append(']').toString();
                    }
                } else if ("limit-page".equals(mode) || "search-fail-two".equals(mode)) {
                    json = "[{\"number\":7},{\"number\":8}]";
                } else if ("bad-number".equals(mode)) {
                    json = "[{\"number\":\"x\"}]";
                } else {
                    json = "[{\"number\":7}]";
                }
            } else if (path.contains("/pulls/") && path.endsWith("/files")) {
                if ("files-object".equals(mode)) {
                    json = "{}";
                } else if ("files-hundred".equals(mode) || "files-overflow".equals(mode)) {
                    if ("files-hundred".equals(mode) && query.contains("page=2")) {
                        json = "[]";
                    } else {
                        StringBuilder sb = new StringBuilder("[");
                        for (int i = 0; i < 100; i++) {
                            if (i > 0) {
                                sb.append(',');
                            }
                            sb.append("{\"filename\":\"src/f").append(i).append(".java\"}");
                        }
                        json = sb.append(']').toString();
                    }
                } else {
                    json = "[{\"filename\":\"src/a.py\"}]";
                }
            } else if (path.matches(".*/pulls/\\d+$")) {
                if ("pull-array".equals(mode)) {
                    json = "[]";
                } else {
                    String created = "sparse".equals(mode) ? "null"
                            : "bad-time".equals(mode) ? "\"nope\""
                            : "offset".equals(mode) ? "\"2026-10-23T09:00:00+02:00\""
                            : "instant-only".equals(mode) ? "\"2026-10-23T24:00:00Z\""
                            : "\"2026-10-23T09:00:00Z\"";
                    String labels = "sparse".equals(mode) ? "\"bug\"" : "[{\"name\":\"bug\"}]";
                    String mergeable = "sparse".equals(mode) ? "" : ",\"mergeable\":true";
                    String sha = "sparse".equals(mode) ? "" : ",\"head\":{\"sha\":\"abc\"}";
                    String body = ("unaccepted".equals(mode) || "unreadable-issue".equals(mode)) ? "Fixes #12" : "no issue";
                    json = "{\"number\":7,\"title\":\"Fix retry\",\"body\":\"" + body + "\","
                            + "\"created_at\":" + created + ",\"updated_at\":\"2026-10-23T10:00:00Z\","
                            + "\"draft\":false,\"state\":\"open\",\"labels\":" + labels + ","
                            + "\"user\":{\"login\":\"dev\"},\"author_association\":\"CONTRIBUTOR\","
                            + "\"additions\":1,\"deletions\":0" + mergeable + sha
                            + ",\"base\":{\"ref\":\"main\"}}";
                }
            } else if (path.contains("/compare/")) {
                if ("sparse".equals(mode) || "compare-fail".equals(mode)) {
                    write(exchange, 404, "{\"message\":\"no\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                json = "{\"behind_by\":\"x\"}";
            } else if (path.contains("/check-runs")) {
                if ("status-shape".equals(mode) || "status-fail".equals(mode) || "sparse".equals(mode)) {
                    write(exchange, 500, "nope".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                if ("full-runs-passing".equals(mode) || "full-runs-failing".equals(mode)) {
                    StringBuilder sb = new StringBuilder("{\"check_runs\":[");
                    for (int i = 0; i < TriageSnapshotCommand.CHECK_RUNS_PER_PAGE; i++) {
                        sb.append(i > 0 ? "," : "").append("{\"status\":\"completed\",\"conclusion\":\"")
                                .append(i == 0 && "full-runs-failing".equals(mode) ? "failure" : "success").append("\"}");
                    }
                    json = sb.append("]}").toString();
                } else {
                    json = "{\"check_runs\":[{\"status\":\"completed\",\"conclusion\":\"success\"}]}";
                }
            } else if (path.endsWith("/status")) {
                if ("status-fail".equals(mode)) {
                    write(exchange, 500, "nope".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                json = "status-shape".equals(mode) ? "{\"statuses\":{}}" : "{\"statuses\":[{\"state\":\"success\"}]}";
            } else if (path.endsWith("/issues/12")) {
                if ("unreadable-issue".equals(mode)) {
                    write(exchange, 404, "{\"message\":\"no\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                json = "unaccepted".equals(mode) ? "{\"labels\":[{\"name\":\"other\"}]}" : "{\"labels\":[{\"name\":\"accepted\"}]}";
            } else if (path.endsWith("/search/issues")) {
                if ("search-fail".equals(mode) || "search-fail-two".equals(mode)) {
                    write(exchange, 500, "nope".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                json = "search-shape".equals(mode) ? "{\"total_count\":\"x\"}" : "{\"total_count\":0}";
            } else {
                write(exchange, 404, "{\"message\":\"no\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            write(exchange, 200, json.getBytes(StandardCharsets.UTF_8));
        });
        server.start();
    }

    private void startFailing() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> write(exchange, 500, "nope".getBytes(StandardCharsets.UTF_8)));
        server.start();
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static Function<String, String> env(Map<String, String> values) {
        return values::get;
    }

    private static void write(com.sun.net.httpserver.HttpExchange exchange, int code, byte[] body) throws IOException {
        exchange.sendResponseHeaders(code, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
