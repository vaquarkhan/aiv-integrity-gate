/*
 * Copyright 2026 Viquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.util.JsonLite;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only GitHub capture that writes an {@code aiv-triage-snapshot/1} file for later replay.
 * It never labels, drafts, comments, or closes a pull request.
 *
 * @author Viquar Khan
 */
public final class TriageSnapshotCommand {

    static final String DEFAULT_API = "https://api.github.com";
    private static final Set<String> OPTIONS = Set.of(
            "--repo", "--output", "--token-env", "--api-base", "--state", "--limit", "--as-of", "--accepted-label");
    private static final Pattern ISSUE_REF = Pattern.compile(
            "(?i)(?:(?:fix(?:es|ed)?|close[sd]?|resolve[sd]?|related(?:\\s+to)?)\\s+#?(\\d+)|github\\.com/[^\\s]+/issues/(\\d+)|#(\\d+))");
    static final int CHECK_RUNS_PER_PAGE = 100;
    private static final Set<String> FAILED = Set.of("failure", "timed_out", "startup_failure", "cancelled", "action_required");

    @FunctionalInterface
    interface Http {
        HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException;
    }

    static Http HTTP = request -> HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
            .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

    private TriageSnapshotCommand() {
    }

    public static int run(String[] args, Function<String, String> env) {
        try {
            Args parsed = Args.parse(args);
            String token = env.apply(parsed.tokenEnv());
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException(parsed.tokenEnv() + " is not set");
            }
            Map<String, Object> snapshot = capture(parsed, token.trim());
            Path parent = parsed.output().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(parsed.output(), JsonLite.write(snapshot) + "\n", StandardCharsets.UTF_8);
            System.out.println("AIV triage snapshot: " + ((List<?>) snapshot.get("pull_requests")).size()
                    + " PR(s) from " + parsed.repo() + "; read-only; side_effects=0");
            return 0;
        } catch (IllegalArgumentException e) {
            System.err.println("AIV triage error: " + e.getMessage());
            return 2;
        } catch (IOException e) {
            System.err.println("AIV triage error: " + e.getMessage());
            return 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("AIV triage error: interrupted");
            return 2;
        }
    }

    static Map<String, Object> capture(Args parsed, String token) throws IOException, InterruptedException {
        String[] repo = splitRepo(parsed.repo());
        List<Map<String, Object>> listed = listPulls(parsed, token, repo[0], repo[1]);
        List<Map<String, Object>> prs = new ArrayList<>();
        Map<String, Integer> openByLogin = new LinkedHashMap<>();
        Map<String, Integer> failingByLogin = new LinkedHashMap<>();
        List<Enriched> enriched = new ArrayList<>();
        Map<String, Long> priorByLogin = new LinkedHashMap<>();
        Set<String> priorFailed = new java.util.HashSet<>();
        for (Map<String, Object> stub : listed) {
            Enriched row = enrich(parsed, token, repo[0], repo[1], stub, priorByLogin, priorFailed);
            enriched.add(row);
            if (Boolean.TRUE.equals(row.open())) {
                String login = row.login();
                openByLogin.merge(login, 1, Integer::sum);
                if (row.failedChecks() != null && row.failedChecks() > 0) {
                    failingByLogin.merge(login, 1, Integer::sum);
                }
            }
        }
        // Per-author counts are only repository-wide when the capture holds every open PR.
        boolean countOpen = "open".equals(parsed.state()) && listed.size() < parsed.limit();
        for (Enriched row : enriched) {
            prs.add(row.toSnapshotPr(openByLogin.get(row.login()), failingByLogin.get(row.login()), countOpen));
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema_version", TriageCommand.SNAPSHOT_SCHEMA);
        root.put("repository", parsed.repo());
        root.put("captured_at", parsed.asOf());
        root.put("pull_requests", prs);
        return root;
    }

    private static List<Map<String, Object>> listPulls(Args parsed, String token, String owner, String name)
            throws IOException, InterruptedException {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int page = 1; out.size() < parsed.limit(); page++) {
            String url = parsed.apiBase() + "/repos/" + owner + "/" + name + "/pulls?state=" + parsed.state()
                    + "&per_page=100&page=" + page;
            Object parsedBody = getJson(url, token);
            if (!(parsedBody instanceof List<?> list)) {
                throw new IOException("GitHub pulls list was not a JSON array");
            }
            if (list.isEmpty()) {
                break;
            }
            for (Object item : list) {
                if (out.size() >= parsed.limit()) {
                    break;
                }
                out.add(asMap(item, "pull"));
            }
            if (list.size() < 100) {
                break;
            }
        }
        return out;
    }

    private static Enriched enrich(Args parsed, String token, String owner, String name, Map<String, Object> stub,
                                   Map<String, Long> priorByLogin, Set<String> priorFailed)
            throws IOException, InterruptedException {
        long number = longVal(stub.get("number"), "pull.number");
        Map<String, Object> pr = asMap(getJson(parsed.apiBase() + "/repos/" + owner + "/" + name + "/pulls/" + number, token),
                "pull");
        Map<String, Object> user = optionalMap(pr.get("user"));
        String login = str(user.get("login"), "unknown");
        boolean open = !"closed".equals(str(pr.get("state"), "open"));
        List<String> files = listFiles(parsed, token, owner, name, number);
        boolean ci = files.stream().anyMatch(TriageSnapshotCommand::ciDefinition);
        String headSha = str(optionalMap(pr.get("head")).get("sha"), "");
        String baseRef = str(optionalMap(pr.get("base")).get("ref"), "");
        Long behind = null;
        if (!headSha.isBlank() && !baseRef.isBlank()) {
            behind = behindBase(parsed, token, owner, name, baseRef, headSha);
        }
        CheckCounts checks = checkCounts(parsed, token, owner, name, headSha);
        Boolean conflicts = conflicts(pr.get("mergeable"));
        String title = str(pr.get("title"), "");
        String body = pr.get("body") == null ? "" : String.valueOf(pr.get("body"));
        Long linkedIssue = firstIssue(title + "\n" + body);
        Boolean accepted = null;
        if (parsed.acceptedLabel() != null) {
            accepted = linkedIssue == null ? Boolean.FALSE
                    : issueAccepted(parsed, token, owner, name, linkedIssue, parsed.acceptedLabel());
        }
        Long prior = priorMerged(parsed, token, owner, name, login, priorByLogin, priorFailed);
        return new Enriched(number, title, body, instant(pr.get("created_at")), instant(pr.get("updated_at")),
                boolOrNull(pr.get("draft")), labels(pr.get("labels")), login, str(pr.get("author_association"), "NONE"),
                instant(pr.get("updated_at")), checks.failed(), checks.missing(), conflicts, behind,
                linkedIssue != null, accepted, ci, files.size(), linesChanged(pr), open, prior);
    }

    private static Long priorMerged(Args parsed, String token, String owner, String name, String login,
                                    Map<String, Long> priorByLogin, Set<String> priorFailed)
            throws IOException, InterruptedException {
        if (priorFailed.contains(login)) {
            return null;
        }
        if (priorByLogin.containsKey(login)) {
            return priorByLogin.get(login);
        }
        String query = "repo:" + owner + "/" + name + " author:" + login + " is:pr is:merged";
        try {
            Object body = getJson(parsed.apiBase() + "/search/issues?q=" + enc(query) + "&per_page=1", token);
            Map<String, Object> search = asMap(body, "search");
            Object total = search.get("total_count");
            if (!(total instanceof Number n) || n.longValue() < 0) {
                priorFailed.add(login);
                return null;
            }
            priorByLogin.put(login, n.longValue());
            return n.longValue();
        } catch (IOException e) {
            priorFailed.add(login);
            return null;
        }
    }

    private static List<String> listFiles(Args parsed, String token, String owner, String name, long number)
            throws IOException, InterruptedException {
        List<String> files = new ArrayList<>();
        for (int page = 1; page <= 20; page++) {
            Object body = getJson(parsed.apiBase() + "/repos/" + owner + "/" + name + "/pulls/" + number
                    + "/files?per_page=100&page=" + page, token);
            if (!(body instanceof List<?> list)) {
                throw new IOException("GitHub pull files were not a JSON array");
            }
            for (Object item : list) {
                files.add(str(asMap(item, "file").get("filename"), ""));
            }
            if (list.size() < 100) {
                return files;
            }
        }
        throw new IOException("GitHub pull files exceeded 2000 entries");
    }

    private static Long behindBase(Args parsed, String token, String owner, String name, String base, String head)
            throws IOException, InterruptedException {
        String url = parsed.apiBase() + "/repos/" + owner + "/" + name + "/compare/"
                + enc(base) + "..." + enc(head);
        try {
            Map<String, Object> compare = asMap(getJson(url, token), "compare");
            Object behind = compare.get("behind_by");
            return behind instanceof Number n ? n.longValue() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static CheckCounts checkCounts(Args parsed, String token, String owner, String name, String sha)
            throws IOException, InterruptedException {
        if (sha.isBlank()) {
            return new CheckCounts(null, null);
        }
        try {
            Map<String, Object> body = asMap(getJson(parsed.apiBase() + "/repos/" + owner + "/" + name
                    + "/commits/" + sha + "/check-runs?per_page=" + CHECK_RUNS_PER_PAGE, token), "check-runs");
            Object runs = body.get("check_runs");
            if (runs instanceof List<?> list && !list.isEmpty()) {
                long failed = 0;
                long missing = 0;
                for (Object item : list) {
                    Map<String, Object> run = asMap(item, "check_run");
                    String status = str(run.get("status"), "");
                    String conclusion = str(run.get("conclusion"), "");
                    if (!"completed".equals(status)) {
                        missing++;
                    } else if (FAILED.contains(conclusion)) {
                        failed++;
                    }
                }
                if (list.size() >= CHECK_RUNS_PER_PAGE) {
                    // A full page may hide more runs: a non-zero count is a lower bound, a zero proves nothing.
                    return new CheckCounts(failed > 0 ? failed : null, missing > 0 ? missing : null);
                }
                return new CheckCounts(failed, missing);
            }
        } catch (IOException ignored) {
            // Fall through to the combined-status endpoint.
        }
        try {
            Map<String, Object> status = asMap(getJson(parsed.apiBase() + "/repos/" + owner + "/" + name
                    + "/commits/" + sha + "/status", token), "status");
            Object statuses = status.get("statuses");
            if (!(statuses instanceof List<?> list)) {
                return new CheckCounts(null, null);
            }
            long failed = 0;
            long missing = 0;
            for (Object item : list) {
                String state = str(asMap(item, "status").get("state"), "");
                if ("pending".equals(state)) {
                    missing++;
                } else if ("failure".equals(state) || "error".equals(state)) {
                    failed++;
                }
            }
            return new CheckCounts(failed, missing);
        } catch (IOException e) {
            return new CheckCounts(null, null);
        }
    }

    private static Boolean issueAccepted(Args parsed, String token, String owner, String name, long issue, String label)
            throws IOException, InterruptedException {
        try {
            Map<String, Object> body = asMap(getJson(parsed.apiBase() + "/repos/" + owner + "/" + name + "/issues/" + issue, token),
                    "issue");
            for (String existing : labels(body.get("labels"))) {
                if (existing.equalsIgnoreCase(label)) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            return null;
        }
    }

    static Object getJson(String url, String token) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "aiv-triage-snapshot")
                .GET()
                .build();
        HttpResponse<String> response = HTTP.send(request);
        int code = response.statusCode();
        if (code < 200 || code >= 300) {
            throw new IOException("GitHub GET " + url + " returned HTTP " + code);
        }
        String body = response.body() == null ? "" : response.body();
        if (body.isBlank()) {
            throw new IOException("GitHub GET " + url + " returned an empty body");
        }
        return JsonLite.parse(body);
    }

    static boolean ciDefinition(String path) {
        String p = path == null ? "" : path.replace('\\', '/').toLowerCase(Locale.ROOT);
        return p.startsWith(".github/") || p.startsWith(".circleci/") || p.startsWith(".buildkite/")
                || p.equals("jenkinsfile") || p.equals(".gitlab-ci.yml") || p.endsWith("/.gitlab-ci.yml");
    }

    static Long firstIssue(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = ISSUE_REF.matcher(text);
        if (!m.find()) {
            return null;
        }
        String captured = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
        return Long.parseLong(captured);
    }

    private static Boolean conflicts(Object mergeable) {
        if (mergeable instanceof Boolean b) {
            return !b;
        }
        return null;
    }

    private static long linesChanged(Map<String, Object> pr) {
        long add = pr.get("additions") instanceof Number n ? n.longValue() : 0;
        long del = pr.get("deletions") instanceof Number n ? n.longValue() : 0;
        return add + del;
    }

    private static List<String> labels(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map && map.get("name") != null) {
                out.add(String.valueOf(map.get("name")));
            } else if (item instanceof String s) {
                out.add(s);
            }
        }
        return out;
    }

    private static String instant(Object raw) {
        if (raw == null) {
            return Instant.EPOCH.toString();
        }
        String value = String.valueOf(raw);
        try {
            return OffsetDateTime.parse(value).toInstant().toString();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(value).toString();
            } catch (DateTimeParseException e2) {
                throw new IllegalArgumentException("GitHub timestamp is not RFC-3339: " + value);
            }
        }
    }

    private static String[] splitRepo(String repo) {
        int slash = repo.indexOf('/');
        if (slash <= 0 || slash == repo.length() - 1 || repo.indexOf('/', slash + 1) >= 0) {
            throw new IllegalArgumentException("--repo must be owner/name");
        }
        return new String[] {repo.substring(0, slash), repo.substring(slash + 1)};
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw, String path) throws IOException {
        if (!(raw instanceof Map<?, ?>)) {
            throw new IOException("GitHub " + path + " was not a JSON object");
        }
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> optionalMap(Object raw) {
        return raw instanceof Map<?, ?> ? (Map<String, Object>) raw : Map.of();
    }

    private static Boolean boolOrNull(Object raw) {
        return raw instanceof Boolean b ? b : null;
    }

    private static String str(Object raw, String dflt) {
        return raw == null ? dflt : String.valueOf(raw);
    }

    private static long longVal(Object raw, String path) {
        if (raw instanceof Number n) {
            return n.longValue();
        }
        throw new IllegalArgumentException(path + " must be a number");
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    record CheckCounts(Long failed, Long missing) {
    }

    record Enriched(long number, String title, String body, String createdAt, String updatedAt, Boolean draft,
                    List<String> labels, String login, String association, String lastActivity, Long failedChecks,
                    Long missingChecks, Boolean conflicts, Long behind, boolean linked, Boolean accepted, boolean ci,
                    int files, long lines, boolean open, Long priorMerged) {
        Map<String, Object> toSnapshotPr(Integer openPrs, Integer failingOpen, boolean countOpen) {
            Map<String, Object> author = new LinkedHashMap<>();
            author.put("login", login);
            author.put("association", association);
            if (priorMerged != null) {
                author.put("prior_merged_prs", priorMerged);
            }
            if (countOpen && openPrs != null) {
                author.put("open_prs", openPrs);
            }
            if (countOpen && failingOpen != null) {
                author.put("failing_open_prs", failingOpen);
            } else if (countOpen) {
                author.put("failing_open_prs", 0);
            }
            if (lastActivity != null) {
                author.put("last_activity_at", lastActivity);
            }
            Map<String, Object> checks = new LinkedHashMap<>();
            if (failedChecks != null) {
                checks.put("observed_failed", failedChecks);
            }
            if (missingChecks != null) {
                checks.put("observed_pending", missingChecks);
            }
            if (conflicts != null) {
                checks.put("conflicts", conflicts);
            }
            Map<String, Object> review = new LinkedHashMap<>();
            Map<String, Object> branch = new LinkedHashMap<>();
            if (behind != null) {
                branch.put("commits_behind_base", behind);
            }
            Map<String, Object> issue = new LinkedHashMap<>();
            issue.put("linked", linked);
            if (accepted != null) {
                issue.put("accepted", accepted);
            }
            Map<String, Object> ciMap = Map.of("definition_touched", ci);
            Map<String, Object> filesMap = new LinkedHashMap<>();
            filesMap.put("changed", files);
            filesMap.put("lines_changed", lines);
            Map<String, Object> pr = new LinkedHashMap<>();
            pr.put("number", number);
            pr.put("title", title);
            pr.put("body", body);
            pr.put("created_at", createdAt);
            pr.put("updated_at", updatedAt);
            if (draft != null) {
                pr.put("draft", draft);
            }
            pr.put("labels", labels);
            pr.put("author", author);
            pr.put("checks", checks);
            pr.put("review", review);
            pr.put("branch", branch);
            pr.put("issue", issue);
            pr.put("ci", ciMap);
            pr.put("files", filesMap);
            return pr;
        }
    }

    record Args(String repo, Path output, String tokenEnv, String apiBase, String state, int limit, String asOf,
                String acceptedLabel) {
        static Args parse(String[] args) {
            if (args.length == 0 || !"snapshot".equals(args[0])) {
                throw new IllegalArgumentException(usage());
            }
            String repo = null, tokenEnv = "GITHUB_TOKEN", apiBase = DEFAULT_API, state = "open", asOf = null,
                    accepted = null;
            Path output = null;
            int limit = 100;
            Set<String> seen = new java.util.HashSet<>();
            for (int i = 1; i < args.length; i++) {
                if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                    throw new IllegalArgumentException("Unknown triage snapshot option or missing value: " + args[i]);
                }
                String option = args[i];
                String value = args[++i];
                if (!seen.add(option)) {
                    throw new IllegalArgumentException("Duplicate " + option);
                }
                if (value.isBlank()) {
                    throw new IllegalArgumentException(option + " must not be blank");
                }
                switch (option) {
                    case "--repo" -> repo = value;
                    case "--output" -> output = Path.of(value);
                    case "--token-env" -> tokenEnv = value;
                    case "--api-base" -> apiBase = trimSlash(value);
                    case "--state" -> {
                        if (!Set.of("open", "closed", "all").contains(value)) {
                            throw new IllegalArgumentException("--state must be open, closed, or all");
                        }
                        state = value;
                    }
                    case "--limit" -> {
                        try {
                            limit = Integer.parseInt(value);
                        } catch (NumberFormatException e) {
                            throw new IllegalArgumentException("--limit must be a positive integer");
                        }
                        if (limit < 1 || limit > 1000) {
                            throw new IllegalArgumentException("--limit must be between 1 and 1000");
                        }
                    }
                    case "--as-of" -> asOf = value;
                    case "--accepted-label" -> accepted = value;
                    default -> throw new IllegalArgumentException("Unknown triage snapshot option: " + option);
                }
            }
            if (repo == null || output == null) {
                throw new IllegalArgumentException("triage snapshot needs --repo and --output");
            }
            if (asOf == null) {
                asOf = Instant.now().toString();
            } else {
                try {
                    Instant.parse(asOf);
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException("--as-of must be RFC-3339 UTC instant, got '" + asOf + "'");
                }
            }
            return new Args(repo, output.toAbsolutePath(), tokenEnv, apiBase, state, limit, asOf, accepted);
        }

        private static String trimSlash(String value) {
            return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
        }
    }

    static String usage() {
        return "Usage: aiv triage replay --input <snapshot.json> --policy <policy.yaml> "
                + "--output-json <result.json> --output-markdown <result.md> [--as-of <RFC-3339>]\n"
                + "       aiv triage snapshot --repo <owner/name> --output <snapshot.json> "
                + "[--token-env GITHUB_TOKEN] [--api-base <url>] [--state open|closed|all] "
                + "[--limit N] [--as-of <RFC-3339>] [--accepted-label <name>]\n"
                + "       aiv triage readiness --input <aiv-report.json> --output-json <readiness.json>\n"
                + "       aiv triage apply --input <aiv-triage-result.json> --repo <owner/name> "
                + "--approve-labels [--token-env GITHUB_TOKEN] [--api-base <url>]";
    }
}
