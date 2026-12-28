/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import com.sun.net.httpserver.HttpServer;
import io.github.vaquarkhan.aiv.adapter.git.MemoryDiffProvider;
import io.github.vaquarkhan.aiv.adapter.github.GithubChecksPublisher;
import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.util.JsonLite;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Vaquar Khan
 */
class MainTest {

    private static final String TIMEOUT_PROP = "aiv.git.timeout.seconds";
    private static String previousTimeout;

    @BeforeAll
    static void tightenGitTimeoutForTests() {
        previousTimeout = System.getProperty(TIMEOUT_PROP);
        System.setProperty(TIMEOUT_PROP, "60");
    }

    @AfterAll
    static void restoreGitTimeout() {
        if (previousTimeout == null) {
            System.clearProperty(TIMEOUT_PROP);
        } else {
            System.setProperty(TIMEOUT_PROP, previousTimeout);
        }
    }

    @AfterEach
    void restoreGithubEnv() {
        Main.GITHUB_ENV = System::getenv;
        Main.SKIP_DECIDER = label -> io.github.vaquarkhan.aiv.adapter.github.GithubSkipLabel.evaluate(label, Main.GITHUB_ENV);
        System.clearProperty(GithubChecksPublisher.CHECKS_URL_PROPERTY);
        System.clearProperty(io.github.vaquarkhan.aiv.adapter.github.GithubPrLabelPublisher.LABELS_API_BASE_PROPERTY);
    }

    @Test
    void versionFlagExitsZeroAndPrintsResolvedVersion() {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(buf, true, StandardCharsets.UTF_8));
            assertEquals(0, Main.run(new String[]{"--version"}));
        } finally {
            System.setOut(prev);
        }
        assertEquals("aiv-cli " + Main.cliVersion(), buf.toString(StandardCharsets.UTF_8).trim());
    }

    @Test
    void runWithDefaultArgsReturnsGitErrorForUnconfiguredWorkspace(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{"--workspace", repo.toString()});
        assertEquals(3, code);
    }

    @Test
    void runWithDiffArg() {
        int code = Main.run(new String[]{"--diff", "HEAD", "--head", "HEAD"});
        assertTrue(code == 0 || code == 1);
    }

    @Test
    void runWithWorkspaceAndNoChangesReturnsZero(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD"
        });
        assertEquals(0, code);
    }

    @Test
    void runWithIncludeDocChecks(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--include-doc-checks"
        });
        assertTrue(code == 0 || code == 1);
    }

    @Test
    void invalidGitRefIsHandledAndReturnsTwo(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "; rm -rf /",
                "--head", "HEAD"
        });
        assertEquals(2, code);
    }

    @Test
    void refsStartingWithDashAreArgumentErrors(@TempDir Path repo) throws Exception {
        initRepo(repo);
        // exit 2 (argument error) rather than 3 (git error): git is never started with an option-shaped ref
        assertEquals(2, Main.run(new String[]{"--workspace", repo.toString(), "--diff", "-x", "--head", "HEAD"}));
        assertEquals(2, Main.run(new String[]{"--workspace", repo.toString(), "--diff", "HEAD", "--head", "-x"}));
        assertEquals(2, Main.run(new String[]{"--workspace", repo.toString(), "--diff", "-h"}));
    }

    @Test
    void gitDiffFailureReturnsThree(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "nonexistent-ref-xyz",
                "--head", "HEAD"
        });
        assertEquals(3, code);
    }

    @Test
    void shortVersionFlagExitsZero() {
        assertEquals(0, Main.run(new String[]{"-V"}));
    }

    @Test
    void readVersionFromStreamNullReturnsDev() {
        assertEquals("dev", Main.readVersionFromStream(null));
    }

    @Test
    void readVersionFromStreamParsesVersion() {
        var in = new ByteArrayInputStream("version=2.3.4\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("2.3.4", Main.readVersionFromStream(in));
    }

    @Test
    void readVersionFromStreamBlankVersionReturnsDev() {
        var in = new ByteArrayInputStream("version=  \n".getBytes(StandardCharsets.UTF_8));
        assertEquals("dev", Main.readVersionFromStream(in));
    }

    @Test
    void readVersionFromStreamIOExceptionReturnsDev() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("no");
            }
        };
        assertEquals("dev", Main.readVersionFromStream(broken));
    }

    @Test
    void bareWorkspaceFlagFailsClosed(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{"--workspace"}));
    }

    @Test
    void bareDiffFlagFailsClosed(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{"--diff"}));
    }

    @Test
    void bareHeadFlagFailsClosed(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{"--head"}));
    }

    @Test
    void unknownFlagFailsClosed(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--not-a-real-flag"
        });
        assertEquals(2, code);
    }

    @Test
    void missingArgValuesFailClosed(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace",
                "--diff",
                "--head",
                "HEAD",
                "--workspace", repo.toString(),
                "--diff", "HEAD"
        });
        assertEquals(2, code);
    }

    @Test
    void mainDelegatesToRunAndUsesExitHandler() {
        int[] code = new int[]{-1};
        var previous = Main.EXIT;
        try {
            Main.EXIT = c -> code[0] = c;
            Main.main(new String[]{"--diff", "; rm -rf /"});
            assertEquals(2, code[0]);
        } finally {
            Main.EXIT = previous;
        }
    }

    @Test
    void canInstantiateMainForCoverage() {
        assertNotNull(new Main());
    }

    @Test
    void explainGatePrintsHelp() {
        assertEquals(0, Main.run(new String[]{"explain", "density"}));
    }

    @Test
    void explainUnknownReturnsOne() {
        assertEquals(1, Main.run(new String[]{"explain", "does-not-exist-xyz"}));
    }

    @Test
    void explainUnknownMentionsDesignRulesPath() {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream prev = System.err;
        try {
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            assertEquals(1, Main.run(new String[]{"explain", "my-custom-rule-id"}));
        } finally {
            System.setErr(prev);
        }
        String msg = err.toString(StandardCharsets.UTF_8);
        assertTrue(msg.contains(".aiv/design-rules.yaml"), msg);
    }

    @Test
    void quietSuppressesStdoutReportInDoctorMode(@TempDir Path repo) throws Exception {
        initRepo(repo);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            assertEquals(0, Main.run(new String[]{
                    "doctor", "--quiet", "--workspace", repo.toString(),
                    "--diff", "HEAD", "--head", "HEAD"
            }));
        } finally {
            System.setOut(prev);
        }
        assertFalse(out.toString(StandardCharsets.UTF_8).contains("=== AIV Report"));
    }

    @Test
    void initWritesConfig(@TempDir Path empty) {
        assertEquals(0, Main.run(new String[]{"init", "--workspace", empty.toString()}));
        assertTrue(Files.exists(empty.resolve(".aiv/config.yaml")));
    }

    @Test
    void initWithPresetWritesConfig(@TempDir Path empty) throws Exception {
        assertEquals(0, Main.run(new String[]{
                "init", "--workspace", empty.toString(), "--preset", "java-ci"
        }));
        String cfg = Files.readString(empty.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("java-ci") || cfg.contains("id: syntax"));
    }

    @Test
    void initWithWorkflowFlagWritesWorkflow(@TempDir Path empty) throws Exception {
        assertEquals(0, Main.run(new String[]{"init", "--workspace", empty.toString(), "--workflow"}));
        assertTrue(Files.exists(empty.resolve(".aiv/config.yaml")));
        String wf = Files.readString(empty.resolve(".github/workflows/aiv.yml"), StandardCharsets.UTF_8);
        assertTrue(wf.contains("vaquarkhan/aiv-integrity-gate@"));
    }

    @Test
    void diffJsonRunsWithoutGit(@TempDir Path empty) throws Exception {
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"baseRef":"memory","headRef":"proposed","files":[
                  {"path":"Ok.java","changeType":"ADDED","content":"class Ok {}\\n"}
                ]}
                """, StandardCharsets.UTF_8);
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                gates:
                  - id: syntax
                    enabled: true
                  - id: density
                    enabled: false
                  - id: design
                    enabled: false
                  - id: dependency
                    enabled: false
                  - id: cohesion
                    enabled: false
                  - id: invariant
                    enabled: false
                """, StandardCharsets.UTF_8);
        assertEquals(0, Main.run(new String[]{
                "--workspace", empty.toString(),
                "--diff-json", json.toString(),
                "--quiet"
        }));
    }

    @Test
    void deterministicFindingsLabelAndCommentFlagsRequireGithubEnvironment(@TempDir Path empty) throws Exception {
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":"Ok.java","changeType":"ADDED","content":"class Ok {}\\n"}]}
                """, StandardCharsets.UTF_8);
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                deterministic_findings_label_gates: [test-adequacy]
                deterministic_findings_label_rules: ["test-adequacy.*"]
                gates:
                  - id: syntax
                    enabled: true
                """, StandardCharsets.UTF_8);
        var prev = Main.GITHUB_ENV;
        Main.GITHUB_ENV = k -> null;
        try {
            // explicit label flag with a custom name: publisher needs GITHUB_TOKEN -> exit 2
            assertEquals(2, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(),
                    "--label-deterministic-findings", "needs-evidence", "--quiet"}));
            assertEquals(2, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(),
                    "--label-ai-slop", "legacy-needs-evidence", "--quiet"}));
            assertEquals(2, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(),
                    "--comment-deterministic-findings", "--quiet"}));
            // env-driven label
            Main.GITHUB_ENV = k -> "AIV_LABEL_DETERMINISTIC_FINDINGS".equals(k) ? "true" : null;
            assertEquals(2, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(), "--quiet"}));
            Main.GITHUB_ENV = k -> "AIV_COMMENT_DETERMINISTIC_FINDINGS".equals(k) ? "true" : null;
            assertEquals(2, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(), "--quiet"}));
        } finally {
            Main.GITHUB_ENV = prev;
        }
        // config-driven: deterministic_findings_pr_label present in .aiv/config.yaml
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                deterministic_findings_pr_label: aiv:findings
                deterministic_findings_pr_comment: true
                gates:
                  - id: syntax
                    enabled: true
                """, StandardCharsets.UTF_8);
        Main.GITHUB_ENV = k -> null;
        try {
            // Outside a GitHub context a config-requested publication is skipped, so a local or pre-commit run
            // with a preset that labels PRs still exits on the gate verdict, not on a missing token.
            assertEquals(1, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(), "--quiet"}),
                    "exit 1 is the gate verdict for this fixture; exit 2 would mean the missing token broke the run");
            // With a token and repo present the same config does try to publish and the failure surfaces.
            Main.GITHUB_ENV = k -> switch (k) {
                case "GITHUB_TOKEN" -> "tok";
                case "GITHUB_REPOSITORY" -> "o/n";
                default -> null;
            };
            assertEquals(2, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(), "--quiet"}));
        } finally {
            Main.GITHUB_ENV = prev;
        }
        assertFalse(Main.inGithubContext(k -> "GITHUB_TOKEN".equals(k) ? "tok" : null));
        assertFalse(Main.inGithubContext(k -> "GITHUB_REPOSITORY".equals(k) ? "o/n" : " "));
        assertFalse(Main.inGithubContext(k -> "GITHUB_REPOSITORY".equals(k) ? "no-slash" : "tok"));
        assertTrue(Main.inGithubContext(k -> "GITHUB_REPOSITORY".equals(k) ? "o/n" : "tok"));
    }

    @Test
    void reviewRoutingGateTierIsPublishedAsALabel(@TempDir Path empty) throws Exception {
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":".github/workflows/ci.yml","changeType":"MODIFIED","content":"on: push\\n"},
                          {"path":"src/main/java/Ok.java","changeType":"ADDED","content":"class Ok {}\\n"}]}
                """, StandardCharsets.UTF_8);
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                gates:
                  - id: syntax
                    enabled: false
                  - id: test-adequacy
                    enabled: false
                  - id: density
                    enabled: false
                  - id: design
                    enabled: false
                  - id: dependency
                    enabled: false
                  - id: cohesion
                    enabled: false
                  - id: review-routing
                    enabled: true
                    config:
                      default_tier: lite
                      tiers:
                        - tier: none
                          paths: [".github/workflows/**"]
                """, StandardCharsets.UTF_8);
        List<String> calls = new java.util.ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String key = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            calls.add(key);
            byte[] body = (key.equals("GET /repos/o/r/issues/5/labels") ? "[{\"name\":\"aiv:review-lite\"}]" : "{}")
                    .getBytes(StandardCharsets.UTF_8);
            int code = key.startsWith("DELETE") ? 204 : key.startsWith("GET /repos/o/r/labels/") ? 404
                    : key.equals("POST /repos/o/r/labels") ? 201 : 200;
            ex.sendResponseHeaders(code, code == 204 ? -1 : body.length);
            if (code != 204) {
                ex.getResponseBody().write(body);
            }
            ex.close();
        });
        server.start();
        var prev = Main.GITHUB_ENV;
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> env = Map.of(
                    "GITHUB_TOKEN", "t", "GITHUB_REPOSITORY", "o/r", "AIV_GITHUB_PR_NUMBER", "5",
                    "AIV_GITHUB_API_BASE", base, "AIV_LABEL_REVIEW_TIER", "true");
            Main.GITHUB_ENV = env::get;
            Path report = empty.resolve("aiv-report.json");
            assertEquals(0, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(),
                    "--quiet", "--output-json", report.toString()}));
            assertTrue(calls.contains("DELETE /repos/o/r/issues/5/labels/aiv:review-lite"), calls.toString());
            assertTrue(calls.contains("POST /repos/o/r/issues/5/labels"), calls.toString());
            String r = Files.readString(report, StandardCharsets.UTF_8);
            assertTrue(r.contains("\"rule_id\": \"review-routing.tier\""), r);
            assertTrue(r.contains("tier=none; rule 0: path .github/workflows/ci.yml"), r);
        } finally {
            Main.GITHUB_ENV = prev;
            server.stop(0);
        }
    }

    private static final io.github.vaquarkhan.aiv.adapter.github.GithubSkipLabel.Decision SKIP =
            new io.github.vaquarkhan.aiv.adapter.github.GithubSkipLabel.Decision(true, true, "maintainer-label",
                    "aiv:skip", 5, "abc123", "alice", "maintain", "pull_request", "labeled");

    /** A change with a syntax error, so an evaluated run would block. */
    private static Path brokenChange(Path dir) throws IOException {
        Path json = dir.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":"src/main/java/Bad.java","changeType":"ADDED","content":"class Bad {\\n"}]}
                """, StandardCharsets.UTF_8);
        return json;
    }

    @Test
    void verifiedSkipLabelWritesReceiptsPublishesNeutralCheckAndClearsLabels(@TempDir Path dir) throws Exception {
        Path json = brokenChange(dir);
        List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String key = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            calls.add(key);
            int code = key.startsWith("DELETE") ? 204 : key.startsWith("GET") ? 200 : 201;
            ex.sendResponseHeaders(code, -1);
            ex.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> env = Map.of("GITHUB_TOKEN", "t", "GITHUB_REPOSITORY", "o/r", "GITHUB_SHA", "abc123",
                    "AIV_GITHUB_PR_NUMBER", "5", "AIV_GITHUB_API_BASE", base,
                    "AIV_GITHUB_CHECKS_URL", base + "/repos/o/r/check-runs");
            Main.GITHUB_ENV = env::get;
            Main.SKIP_DECIDER = label -> {
                assertEquals("aiv:skip", label);
                return SKIP;
            };
            Path report = dir.resolve("aiv-report.json");
            Path sarif = dir.resolve("aiv.sarif");
            Path audit = dir.resolve("audit.jsonl");
            assertEquals(0, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(),
                    "--quiet", "--skip-label", "aiv:skip", "--output-json", report.toString(),
                    "--output-sarif", sarif.toString(), "--audit-log", audit.toString(), "--publish-github-checks",
                    "--label-pr-on-advisory", "--label-review-tier"}));

            String r = Files.readString(report, StandardCharsets.UTF_8);
            assertTrue(r.contains("\"skipped\": true"), r);
            assertTrue(r.contains("\"passed\": false"), r);
            assertTrue(r.contains("\"fully_checked\": false"), r);
            assertTrue(r.contains("\"verdict\":\"skipped\""), r);
            assertTrue(r.contains("\"actor\":\"alice\""), r);
            assertTrue(r.contains("\"gates\": []"), r);
            assertTrue(Files.readString(sarif, StandardCharsets.UTF_8).contains("\"skipped\": true"));
            String[] line = Files.readString(audit, StandardCharsets.UTF_8).trim().split("\\s+");
            String record = new String(java.util.Base64.getDecoder().decode(line[2]), StandardCharsets.UTF_8);
            assertTrue(record.contains("\"skip\":{\"verdict\":\"skipped\",\"reason\":\"maintainer-label\""), record);
            assertTrue(record.contains("\"actor\":\"alice\",\"actor_role\":\"maintain\""), record);
            assertTrue(calls.contains("POST /repos/o/r/check-runs"), calls.toString());
            assertTrue(bodies.stream().anyMatch(b -> b.contains("\"conclusion\":\"neutral\"")), bodies.toString());
            assertTrue(calls.contains("DELETE /repos/o/r/issues/5/labels/aiv:advisory"), calls.toString());
            assertTrue(calls.stream().noneMatch(c -> c.contains("review")), calls.toString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusedSkipLabelRunsGatesAndRecordsTheRefusal(@TempDir Path dir) throws Exception {
        Path json = brokenChange(dir);
        Main.GITHUB_ENV = k -> null;
        Main.SKIP_DECIDER = label -> new io.github.vaquarkhan.aiv.adapter.github.GithubSkipLabel.Decision(false, true,
                "@eve has role 'read'; triage, write, maintain or admin is required", label, 5, "abc123", "eve", "read",
                "pull_request", "labeled");
        Path report = dir.resolve("aiv-report.json");
        assertEquals(1, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(), "--quiet",
                "--skip-label", "aiv:skip", "--output-json", report.toString()}));
        String r = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(r.contains("\"skipped\": false"), r);
        assertTrue(r.contains("[SKIP-LABEL-REFUSED] label 'aiv:skip' is on the pull request but did not skip AIV"), r);
        assertTrue(r.contains("\"id\": \"syntax\""), r);
    }

    @Test
    void doctorModeNeverConsultsTheSkipLabel(@TempDir Path dir) throws Exception {
        Path json = brokenChange(dir);
        Main.GITHUB_ENV = k -> null;
        Main.SKIP_DECIDER = label -> {
            throw new AssertionError("doctor must not skip");
        };
        assertEquals(0, Main.run(new String[]{"doctor", "--workspace", dir.toString(), "--diff-json", json.toString(),
                "--quiet", "--skip-label", "aiv:skip"}));
    }

    @Test
    void defaultSkipDeciderOutsideAPullRequestRunsTheGates(@TempDir Path dir) throws Exception {
        Path json = brokenChange(dir);
        Main.GITHUB_ENV = k -> "GITHUB_EVENT_NAME".equals(k) ? "push" : null;
        Path report = dir.resolve("aiv-report.json");
        assertEquals(1, Main.run(new String[]{"--workspace", dir.toString(), "--diff-json", json.toString(), "--quiet",
                "--skip-label", "aiv:skip", "--output-json", report.toString()}));
        String r = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(r.contains("\"skipped\": false"), r);
        assertFalse(r.contains("SKIP-LABEL"), r);
    }

    @Test
    void deterministicFindingsLabelAndCommentPublishAgainstGithubApi(@TempDir Path empty) throws Exception {
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":"src/main/java/Ok.java","changeType":"ADDED","content":"class Ok {}\\n"}]}
                """, StandardCharsets.UTF_8);
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                deterministic_findings_pr_label: aiv:findings
                deterministic_findings_pr_comment: true
                gates:
                  - id: syntax
                    enabled: true
                  - id: test-adequacy
                    enabled: true
                    severity: warn
                  - id: density
                    enabled: false
                  - id: design
                    enabled: false
                  - id: dependency
                    enabled: false
                  - id: cohesion
                    enabled: false
                """, StandardCharsets.UTF_8);
        List<String> calls = new java.util.ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String key = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
            calls.add(key);
            byte[] body = key.endsWith("/comments") && key.startsWith("GET") ? "[]".getBytes(StandardCharsets.UTF_8)
                    : "{}".getBytes(StandardCharsets.UTF_8);
            int code = key.startsWith("POST") && key.endsWith("/comments") ? 201 : 200;
            ex.sendResponseHeaders(code, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        var prev = Main.GITHUB_ENV;
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> env = Map.of(
                    "GITHUB_TOKEN", "t", "GITHUB_REPOSITORY", "o/r", "AIV_GITHUB_PR_NUMBER", "5",
                    "AIV_GITHUB_API_BASE", base, "AIV_GITHUB_FINDINGS_API_BASE", base);
            Main.GITHUB_ENV = env::get;
            // missing-tests stays in JSON but is hidden from the normal-review ticket; the findings label clears,
            // while the shape-first review ticket is still posted.
            assertEquals(0, Main.run(new String[]{"--workspace", empty.toString(), "--diff-json", json.toString(), "--quiet"}));
            assertTrue(calls.stream().anyMatch(c -> c.equals("DELETE /repos/o/r/issues/5/labels/aiv:findings")), calls.toString());
            assertTrue(calls.stream().anyMatch(c -> c.equals("POST /repos/o/r/issues/5/comments")), calls.toString());
        } finally {
            Main.GITHUB_ENV = prev;
            server.stop(0);
        }
    }

    @Test
    void configFromWorkspaceFlagIsAccepted(@TempDir Path empty) throws Exception {
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":"Ok.java","changeType":"ADDED","content":"class Ok {}\\n"}]}
                """, StandardCharsets.UTF_8);
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                gates:
                  - id: syntax
                    enabled: true
                  - id: density
                    enabled: false
                  - id: design
                    enabled: false
                  - id: dependency
                    enabled: false
                  - id: cohesion
                    enabled: false
                  - id: invariant
                    enabled: false
                """, StandardCharsets.UTF_8);
        assertEquals(0, Main.run(new String[]{
                "--workspace", empty.toString(),
                "--diff-json", json.toString(),
                "--config-from-workspace",
                "--quiet"
        }));
    }

    @Test
    void mechanicalFixAndMissingDiffJson(@TempDir Path empty) throws Exception {
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                gates:
                  - id: syntax
                    enabled: true
                  - id: density
                    enabled: false
                  - id: design
                    enabled: false
                  - id: dependency
                    enabled: false
                  - id: cohesion
                    enabled: false
                  - id: invariant
                    enabled: false
                """, StandardCharsets.UTF_8);
        Path java = empty.resolve("Broken.java");
        Files.writeString(java, "<<<<<<< HEAD\nclass A {}\n=======\nclass B {}\n>>>>>>> x\n", StandardCharsets.UTF_8);
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":"Broken.java","changeType":"MODIFIED","content":"class A {}\\n"}]}
                """, StandardCharsets.UTF_8);
        assertEquals(0, Main.run(new String[]{
                "--workspace", empty.toString(),
                "--diff-json", json.toString(),
                "--fix",
                "--quiet"
        }));
        assertFalse(Files.readString(java, StandardCharsets.UTF_8).contains("<<<<<<<"));
        assertEquals(2, Main.run(new String[]{
                "--workspace", empty.toString(),
                "--diff-json", empty.resolve("missing.json").toString(),
                "--quiet"
        }));
    }

    @Test
    void publishPrCommentsFlagInvokesPublisher(@TempDir Path empty) throws Exception {
        Path json = empty.resolve("proposed.json");
        Files.writeString(json, """
                {"files":[{"path":"Ok.java","changeType":"ADDED","content":"class Ok {}\\n"}]}
                """, StandardCharsets.UTF_8);
        Files.createDirectories(empty.resolve(".aiv"));
        Files.writeString(empty.resolve(".aiv/config.yaml"), """
                schema_version: 1
                gates:
                  - id: syntax
                    enabled: true
                  - id: density
                    enabled: false
                  - id: design
                    enabled: false
                  - id: dependency
                    enabled: false
                  - id: cohesion
                    enabled: false
                  - id: invariant
                    enabled: false
                """, StandardCharsets.UTF_8);
        var prev = Main.GITHUB_ENV;
        Main.GITHUB_ENV = k -> null;
        try {
            // pass run → publisher no-ops without token
            assertEquals(0, Main.run(new String[]{
                    "--workspace", empty.toString(),
                    "--diff-json", json.toString(),
                    "--publish-pr-comments",
                    "--quiet"
            }));
        } finally {
            Main.GITHUB_ENV = prev;
        }
    }

    @Test
    void applyMechanicalFixUnit(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("X.java");
        Files.writeString(f, "<<<<<<< HEAD\nx\n=======\ny\n>>>>>>> z\n", StandardCharsets.UTF_8);
        var inner = new MemoryDiffProvider(new Diff("a", "b", List.of(
                new ChangedFile("X.java", ChangedFile.ChangeType.MODIFIED, "x")), ""));
        var out = Main.applyMechanicalFix(dir, "a", "b", inner);
        Diff d = out.getDiff(dir, "a", "b");
        assertEquals(1, d.getChangedFiles().size());
        assertFalse(d.getChangedFiles().get(0).getContent().contains("<<<<<<<"));
    }

    @Test
    void applyMechanicalFixNeverReadsFilesOutsideTheWorkspace(@TempDir Path dir) throws Exception {
        Path ws = Files.createDirectories(dir.resolve("ws"));
        Path outside = dir.resolve("Secret.java");
        Files.writeString(outside, "secret-outside-content\n", StandardCharsets.UTF_8);
        Files.writeString(ws.resolve("In.java"), "class In {}\n", StandardCharsets.UTF_8);
        var inner = new MemoryDiffProvider(new Diff("a", "b", List.of(
                new ChangedFile("../Secret.java", ChangedFile.ChangeType.MODIFIED, "diff-content"),
                new ChangedFile(outside.toString(), ChangedFile.ChangeType.MODIFIED, "abs-content"),
                new ChangedFile("In.java", ChangedFile.ChangeType.MODIFIED, "stale")), ""));
        Diff d = Main.applyMechanicalFix(ws, "a", "b", inner).getDiff(ws, "a", "b");
        assertEquals(3, d.getChangedFiles().size());
        assertEquals("diff-content", d.getChangedFiles().get(0).getContent(), "escaping path keeps diff content");
        assertEquals("abs-content", d.getChangedFiles().get(1).getContent(), "absolute path keeps diff content");
        assertEquals("class In {}\n", d.getChangedFiles().get(2).getContent(), "in-workspace file is re-read");
        assertEquals("secret-outside-content\n", Files.readString(outside, StandardCharsets.UTF_8));
    }

    @Test
    void doctorExitsZeroOnCleanRepo(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(0, Main.run(new String[]{
                "doctor", "--workspace", repo.toString(),
                "--diff", "HEAD", "--head", "HEAD"
        }));
    }

    @Test
    void explainWithoutGateIdReturnsOne() {
        assertEquals(1, Main.run(new String[]{"explain"}));
    }

    @Test
    void initWhenWorkspaceIsFileReturnsOne(@TempDir Path root) throws Exception {
        Path f = root.resolve("not-a-directory");
        Files.writeString(f, "x", StandardCharsets.UTF_8);
        assertEquals(1, Main.run(new String[]{"init", "--workspace", f.toString()}));
    }

    @Test
    void doctorFlagSetsInformationalMode(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(0, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--doctor"
        }));
    }

    @Test
    void doctorOutputJsonContainsDoctorNotice(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Path json = repo.resolve("doctor-report.json");
        assertEquals(0, Main.run(new String[]{
                "doctor",
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--output-json", json.toString()
        }));
        String jsonText = Files.readString(json, StandardCharsets.UTF_8);
        assertTrue(jsonText.contains("[DOCTOR]"));
        assertTrue(jsonText.contains("\"doctor_mode\": true"), jsonText);
        Object doc = JsonLite.parse(jsonText);
        String head = EvidenceCommands.revParse(repo, "HEAD");
        assertEquals(head, JsonLite.get(doc, "head_sha"));
        assertEquals(head, JsonLite.get(doc, "base_sha"));
        assertTrue(JsonLite.str(JsonLite.get(doc, "policy_digest")).matches("sha256:[0-9a-f]{64}"), jsonText);
        assertTrue(JsonLite.str(JsonLite.get(doc, "evidence_digest")).matches("sha256:[0-9a-f]{64}"), jsonText);
    }

    @Test
    void relativeOutputPathsResolveAgainstTheWorkspaceNotTheWorkingDirectory(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Path cwd = Path.of("").toAbsolutePath();
        assertFalse(cwd.startsWith(repo.toAbsolutePath()), "the test JVM runs outside the selected repository");
        String rel = "aiv-out-" + System.nanoTime();
        assertEquals(0, Main.run(new String[]{
                "--output-json", rel + "/r.json",
                "--output-sarif", rel + "/r.sarif",
                "--output-fix-brief", rel + "/brief.md",
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD"
        }));
        assertTrue(Files.isRegularFile(repo.resolve(rel + "/r.json")));
        assertTrue(Files.isRegularFile(repo.resolve(rel + "/r.sarif")));
        assertTrue(Files.isRegularFile(repo.resolve(rel + "/brief.md")));
        assertFalse(Files.exists(cwd.resolve(rel)), "nothing is written under the shell working directory");

        Path elsewhere = repo.resolve("abs/r.json").toAbsolutePath();
        assertEquals(elsewhere, Main.underWorkspace(Path.of("/ignored"), elsewhere));
        assertEquals(repo.resolve("x.json").toAbsolutePath().normalize(),
                Main.underWorkspace(repo, Path.of("sub/../x.json")));
        assertNull(Main.underWorkspace(repo, null));
    }

    @Test
    void outputFixBriefWritesBriefForPassingRun(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Path brief = repo.resolve("out/aiv-fix-brief.md");
        assertEquals(0, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--output-fix-brief", brief.toString()
        }));
        String md = Files.readString(brief, StandardCharsets.UTF_8);
        assertTrue(md.startsWith("# AIV fix brief"), md);
        assertTrue(md.contains("Verdict: **PASSED**"), md);
        assertEquals(2, Main.run(new String[]{"--output-fix-brief"}));
    }

    @Test
    void labelReviewTierWithoutRoutingGateIsAConfigurationError(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--label-review-tier", "aiv:tier-"
        }));
        assertEquals(2, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--label-review-tier"
        }));
    }

    @Test
    void outputJsonWritesReport(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Path json = repo.resolve("aiv-report.json");
        assertEquals(0, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--output-json", json.toString()
        }));
        assertTrue(Files.exists(json));
        String report = Files.readString(json);
        assertTrue(report.contains("\"schema_version\": 3"));
        assertTrue(report.contains("\"doctor_mode\": false"));
    }

    @Test
    void baselineRelativePathIsAccepted(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Files.createDirectories(repo.resolve(".aiv"));
        Files.writeString(repo.resolve(".aiv/baseline.txt"), "# empty\n", StandardCharsets.UTF_8);
        assertEquals(0, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--baseline", ".aiv/baseline.txt"
        }));
    }

    @Test
    void baselineAbsolutePathIsAccepted(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Files.createDirectories(repo.resolve(".aiv"));
        Path baseline = repo.resolve(".aiv/baseline.txt");
        Files.writeString(baseline, "# empty\n", StandardCharsets.UTF_8);
        assertEquals(0, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--baseline", baseline.toAbsolutePath().toString()
        }));
    }

    @Test
    void publishGithubChecksWithoutTokenReturnsTwo(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--publish-github-checks"
        }));
    }

    @Test
    void publishGithubChecksInterruptReturnsTwo(@TempDir Path repo) throws Exception {
        CountDownLatch inHandler = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/repos/o/n/check-runs", exchange -> {
            inHandler.countDown();
            try {
                Thread.sleep(300_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(500, 0);
            exchange.close();
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        try {
            int port = server.getAddress().getPort();
            System.setProperty(GithubChecksPublisher.CHECKS_URL_PROPERTY,
                    "http://127.0.0.1:" + port + "/repos/o/n/check-runs");
            Main.GITHUB_ENV = Map.of(
                    "GITHUB_TOKEN", "tok",
                    "GITHUB_REPOSITORY", "o/n",
                    "GITHUB_SHA", "abcde"
            )::get;
            initRepo(repo);
            AtomicInteger code = new AtomicInteger(-99);
            Thread worker = new Thread(() -> code.set(Main.run(new String[]{
                    "--workspace", repo.toString(),
                    "--diff", "HEAD",
                    "--head", "HEAD",
                    "--publish-github-checks"
            })));
            worker.start();
            assertTrue(inHandler.await(30, TimeUnit.SECONDS));
            worker.interrupt();
            worker.join(TimeUnit.MINUTES.toMillis(1));
            assertEquals(2, code.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void publishGithubChecksWithEnvPostsSuccessfully(@TempDir Path repo) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/repos/o/n/check-runs", exchange -> {
            exchange.sendResponseHeaders(201, 0);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            System.setProperty(GithubChecksPublisher.CHECKS_URL_PROPERTY,
                    "http://127.0.0.1:" + port + "/repos/o/n/check-runs");
            Main.GITHUB_ENV = Map.of(
                    "GITHUB_TOKEN", "tok",
                    "GITHUB_REPOSITORY", "o/n",
                    "GITHUB_SHA", "abcde"
            )::get;
            initRepo(repo);
            assertEquals(0, Main.run(new String[]{
                    "--workspace", repo.toString(),
                    "--diff", "HEAD",
                    "--head", "HEAD",
                    "--publish-github-checks"
            }));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void labelPrOnAdvisoryWithoutTokenReturnsTwo(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--label-pr-on-advisory"
        }));
    }

    @Test
    void labelPrOnAdvisoryPostsWhenClean(@TempDir Path repo) throws Exception {
        AtomicInteger deletes = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.contains("/labels/") && "GET".equals(method)) {
                exchange.sendResponseHeaders(200, 0);
                exchange.close();
                return;
            }
            if ("DELETE".equals(method)) {
                deletes.incrementAndGet();
                exchange.sendResponseHeaders(204, 0);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(500, 0);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            System.setProperty(
                    io.github.vaquarkhan.aiv.adapter.github.GithubPrLabelPublisher.LABELS_API_BASE_PROPERTY,
                    "http://127.0.0.1:" + port);
            Main.GITHUB_ENV = Map.of(
                    "GITHUB_TOKEN", "tok",
                    "GITHUB_REPOSITORY", "o/n",
                    "AIV_GITHUB_PR_NUMBER", "12"
            )::get;
            initRepo(repo);
            assertEquals(0, Main.run(new String[]{
                    "--workspace", repo.toString(),
                    "--diff", "HEAD",
                    "--head", "HEAD",
                    "--label-pr-on-advisory", "custom:slop"
            }));
            assertEquals(1, deletes.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void labelPrOnAdvisoryViaEnvFlag(@TempDir Path repo) throws Exception {
        AtomicInteger deletes = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(200, 0);
                exchange.close();
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod())) {
                deletes.incrementAndGet();
                exchange.sendResponseHeaders(204, 0);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(500, 0);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            System.setProperty(
                    io.github.vaquarkhan.aiv.adapter.github.GithubPrLabelPublisher.LABELS_API_BASE_PROPERTY,
                    "http://127.0.0.1:" + port);
            Main.GITHUB_ENV = name -> switch (name) {
                case "GITHUB_TOKEN" -> "tok";
                case "GITHUB_REPOSITORY" -> "o/n";
                case "AIV_GITHUB_PR_NUMBER" -> "12";
                case "AIV_LABEL_PR_ON_ADVISORY" -> "true";
                case "AIV_PR_ADVISORY_LABEL" -> "env:slop";
                default -> null;
            };
            initRepo(repo);
            assertEquals(0, Main.run(new String[]{
                    "--workspace", repo.toString(),
                    "--diff", "HEAD",
                    "--head", "HEAD"
            }));
            assertEquals(1, deletes.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void firstNonBlankHelper() {
        assertEquals("a", Main.firstNonBlank(null, "  ", "a", "b"));
        assertNull(Main.firstNonBlank(null, " ", ""));
        assertNull(Main.firstNonBlank((String[]) null));
    }

    @Test
    void outputSarifWritesReport(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Path sarif = repo.resolve("aiv.sarif");
        assertEquals(0, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--output-sarif", sarif.toString()
        }));
        assertTrue(Files.exists(sarif));
        assertTrue(Files.readString(sarif).contains("\"version\": \"2.1.0\""));
    }

    @Test
    void invalidWarningsExitCodeReturnsTwo() {
        assertEquals(2, Main.run(new String[]{"--warnings-exit-code", "not-a-number"}));
    }

    @Test
    void mergeWarningsExitUsesConfiguredCodeWhenPassedWithNotices() {
        var last = new AIVResult(true, List.of(GateResult.pass("g")), List.of("warn"));
        assertEquals(4, Main.mergeWarningsExit(0, 4, last));
    }

    @Test
    void mergeWarningsExitKeepsCoreWhenNoNotices() {
        var last = new AIVResult(true, List.of(GateResult.pass("g")), List.of());
        assertEquals(0, Main.mergeWarningsExit(0, 4, last));
    }

    @Test
    void mergeWarningsExitKeepsFailureExit() {
        var last = new AIVResult(true, List.of(GateResult.pass("g")), List.of("w"));
        assertEquals(1, Main.mergeWarningsExit(1, 4, last));
    }

    @Test
    void mergeWarningsExitWhenLastNull() {
        assertEquals(0, Main.mergeWarningsExit(0, 4, null));
    }

    @Test
    void mergeWarningsExitWhenRunDidNotPass() {
        var last = new AIVResult(true, List.of(GateResult.pass("g")), List.of("w"));
        assertEquals(0, Main.mergeWarningsExit(0, 0, last));
    }

    @Test
    void mergeWarningsExitWhenPassedButNoNoticesDoesNotRemap() {
        var last = new AIVResult(true, List.of(GateResult.pass("g")), List.of());
        assertEquals(0, Main.mergeWarningsExit(0, 9, last));
    }

    @Test
    void mergeWarningsExitWhenFailedKeepsCoreExit() {
        var last = new AIVResult(false, List.of(GateResult.fail("g", "x")), List.of("w"));
        assertEquals(1, Main.mergeWarningsExit(1, 9, last));
    }

    @Test
    void readVersionFromStreamIoExceptionOnLoadReturnsDev() {
        InputStream in = new InputStream() {
            private int n;

            @Override
            public int read() throws IOException {
                if (n++ == 0) {
                    return 'x';
                }
                throw new IOException("x");
            }
        };
        assertEquals("dev", Main.readVersionFromStream(in));
    }

    @Test
    void outputJsonWhenTargetIsDirectoryReturnsTwo(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Path dir = repo.resolve("isdir");
        Files.createDirectory(dir);
        assertEquals(2, Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--output-json", dir.toString()
        }));
    }

    @Test
    void warningsExitCodeParsesWithNormalRun(@TempDir Path repo) throws Exception {
        initRepo(repo);
        int code = Main.run(new String[]{
                "--workspace", repo.toString(),
                "--diff", "HEAD",
                "--head", "HEAD",
                "--warnings-exit-code", "9"
        });
        assertTrue(code == 0 || code == 1 || code == 9);
    }

    @Test
    void initBareWorkspaceFlagIsASetupErrorNotTheCurrentDirectory() {
        var e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> InitCommand.parseArgs(new String[]{"--workspace"}));
        assertTrue(e.getMessage().contains("--workspace needs a value"), e.getMessage());
    }

    @Test
    void tailReturnsEmptyWhenAtMostOneArg() throws Exception {
        Method tail = Main.class.getDeclaredMethod("tail", String[].class);
        tail.setAccessible(true);
        assertEquals(0, ((String[]) tail.invoke(null, (Object) new String[]{"doctor"})).length);
    }

    @Test
    void tailCopiesArgsAfterFirst() throws Exception {
        Method tail = Main.class.getDeclaredMethod("tail", String[].class);
        tail.setAccessible(true);
        String[] r = (String[]) tail.invoke(null, (Object) new String[]{"init", "--workspace", "x"});
        assertEquals(2, r.length);
        assertEquals("--workspace", r[0]);
        assertEquals("x", r[1]);
    }

    @Test
    void initRejectsUnknownOptionsMissingValuesDuplicatesAndUnknownPresets(@TempDir Path dir) {
        String ws = dir.toString();
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--presett", "minimal"}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "extra"}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace"}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--preset"}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--preset", "--workflow"}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--preset", " "}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--workspace", ws}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--preset", "minimal", "--preset", "java-ci"}));
        assertEquals(2, Main.run(new String[]{"init", "--workspace", ws, "--preset", "no-such-preset"}));
        assertFalse(Files.exists(dir.resolve(".aiv")), "a rejected init writes nothing");
    }

    @Test
    void normalModeRejectsUnknownOptionsAndMissingValues() {
        assertEquals(2, Main.run(new String[]{"--require-trusted-confg"}));
        assertEquals(2, Main.run(new String[]{"--workspace"}));
        assertEquals(2, Main.run(new String[]{"--diff"}));
        assertEquals(2, Main.run(new String[]{"--head"}));
        assertEquals(2, Main.run(new String[]{"--diff-json"}));
        assertEquals(2, Main.run(new String[]{"--baseline"}));
        assertEquals(2, Main.run(new String[]{"--output-json"}));
        assertEquals(2, Main.run(new String[]{"--output-sarif"}));
        assertEquals(2, Main.run(new String[]{"--warnings-exit-code"}));
        assertEquals(2, Main.run(new String[]{"unexpected-positional"}));
    }

    @Test
    void requireTrustedConfigRejectsMemoryDiff(@TempDir Path repo) throws Exception {
        Path diff = repo.resolve("diff.json");
        Files.writeString(diff, "{\"files\":[]}", StandardCharsets.UTF_8);
        assertEquals(2, Main.run(new String[]{"--workspace", repo.toString(), "--diff-json", diff.toString(),
                "--require-trusted-config"}));
    }

    @Test
    void requireTrustedConfigRejectsFallbackAndAcceptsCommittedPolicy(@TempDir Path repo) throws Exception {
        initRepo(repo);
        assertEquals(2, Main.run(new String[]{"--workspace", repo.toString(), "--diff", "HEAD", "--head", "HEAD",
                "--require-trusted-config"}));
        Files.createDirectories(repo.resolve(".aiv"));
        Files.writeString(repo.resolve(".aiv/config.yaml"), "schema_version: 1\ngates: []\n",
                StandardCharsets.UTF_8);
        runGit(repo, "add", ".aiv/config.yaml");
        runGit(repo, "commit", "-m", "add policy");
        int accepted = Main.run(new String[]{"--workspace", repo.toString(), "--diff", "HEAD", "--head", "HEAD",
                "--require-trusted-config", "--quiet"});
        assertTrue(accepted == 0 || accepted == 1);
        Files.writeString(repo.resolve(".aiv/design-rules.yaml"), "constraints: []\n", StandardCharsets.UTF_8);
        assertEquals(2, Main.run(new String[]{"--workspace", repo.toString(), "--diff", "HEAD", "--head", "HEAD",
                "--require-trusted-config", "--quiet"}));
    }

    @Test
    void defaultBaseRefRunConsumesFrozenTrustedSidecars(@TempDir Path repo) throws Exception {
        initRepo(repo);
        Files.createDirectories(repo.resolve(".aiv"));
        Files.writeString(repo.resolve(".aiv/config.yaml"), """
                schema_version: 1
                gates:
                  - {id: design, enabled: true}
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve(".aiv/design-rules.yaml"), """
                constraints:
                  - id: no-exit
                    keywords: [java]
                    forbidden_calls: [System.exit]
                """, StandardCharsets.UTF_8);
        runGit(repo, "add", ".aiv");
        runGit(repo, "commit", "-m", "trusted policy");
        Files.writeString(repo.resolve(".aiv/design-rules.yaml"), "constraints: []\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("Bad.java"), "class Bad { void x(){ System.exit(1); } }\n", StandardCharsets.UTF_8);
        runGit(repo, "add", ".");
        runGit(repo, "commit", "-m", "attempt sidecar bypass");
        assertEquals(1, Main.run(new String[]{"--workspace", repo.toString(), "--diff", "HEAD^",
                "--head", "HEAD", "--quiet"}));
    }

    private static void initRepo(Path repo) throws Exception {
        runGit(repo, "init");
        runGit(repo, "config", "user.email", "test@example.com");
        runGit(repo, "config", "user.name", "Test User");
        Files.writeString(repo.resolve("seed.txt"), "seed\n", StandardCharsets.UTF_8);
        runGit(repo, "add", "seed.txt");
        runGit(repo, "commit", "-m", "seed");
    }

    private static String runGit(Path repo, String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = "git";
        System.arraycopy(args, 0, command, 1, args.length);

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(repo.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        int code = p.waitFor();
        try (var reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String out = reader.lines().reduce("", (a, b) -> a.isEmpty() ? b : a + "\n" + b);
            if (code != 0) {
                throw new RuntimeException("git failed:\n" + out);
            }
            return out;
        }
    }
}
