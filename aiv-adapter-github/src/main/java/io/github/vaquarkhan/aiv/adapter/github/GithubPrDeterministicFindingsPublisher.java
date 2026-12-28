/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.model.NotChecked;
import io.github.vaquarkhan.aiv.model.ReviewDisposition;
import io.github.vaquarkhan.aiv.util.JsonLite;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Publishes one deterministic AIV findings comment on a pull request.
 *
 * <p>The comment is deliberately evidence-oriented. It lists rules, paths, lines and fixed remediation
 * text, but it does not infer whether a human or an AI wrote the change. Legacy AI-SLOP labels remain
 * accepted through v1 compatibility aliases, but new policies should use neutral finding labels.
 */
public final class GithubPrDeterministicFindingsPublisher {

    /** Stable marker used to find and update AIV's own aggregate comment. */
    public static final String MARKER = "<!-- aiv-deterministic-findings -->";
    /** Override base URL for tests, GitHub Enterprise, or an API proxy. */
    public static final String API_BASE_PROPERTY = "aiv.github.findings.api.base";
    private static final int MAX_FINDINGS = 40;
    static final int MAX_VISIBLE_PER_ADVISORY_RULE = 5;
    static final int MAX_NOT_CHECKED = 20;
    static final int COMMENTS_PER_PAGE = 100;
    static final int MAX_COMMENT_PAGES = 30;

    private GithubPrDeterministicFindingsPublisher() {
    }

    /** A finding paired with its gate ID and whether that gate blocks CI. */
    public record SelectedFinding(String gateId, boolean blocksCi, Finding finding) {
        public SelectedFinding {
            Objects.requireNonNull(gateId, "gateId");
            Objects.requireNonNull(finding, "finding");
        }
    }

    /**
     * Selects failed findings using optional gate and rule filters. Empty filters mean every failed
     * finding. A rule family ending {@code .*} matches its prefix, for example {@code security.*}.
     */
    public static List<SelectedFinding> select(AIVResult result, Collection<String> gateFilter,
                                                Collection<String> ruleFilter) {
        List<String> gates = normalize(gateFilter);
        List<String> rules = normalize(ruleFilter);
        List<SelectedFinding> selected = new ArrayList<>();
        if (result == null) {
            return selected;
        }
        ReviewDisposition review = ReviewDisposition.fromNotices(result.getNotices()).orElse(null);
        Map<String, Integer> advisoryPerRule = new java.util.HashMap<>();
        for (GateResult gate : result.getGateResults()) {
            if (gate.isPassed() || !matches(gates, gate.getGateId())) {
                continue;
            }
            for (Finding finding : gate.getFindings()) {
                if (matches(rules, finding.getRuleId())
                        && (review == null || review.showFinding(gate.blocksCi(), finding))) {
                    if (!gate.blocksCi() && advisoryPerRule.merge(finding.getRuleId(), 1, Integer::sum)
                            > MAX_VISIBLE_PER_ADVISORY_RULE) {
                        continue;
                    }
                    selected.add(new SelectedFinding(gate.getGateId(), gate.blocksCi(), finding));
                }
            }
        }
        selected.sort(Comparator.comparingInt((SelectedFinding s) -> s.blocksCi() ? 0 : 1)
                .thenComparing(SelectedFinding::gateId)
                .thenComparing(s -> s.finding().getFilePath())
                .thenComparingInt(s -> s.finding().getStartLine())
                .thenComparing(s -> s.finding().getRuleId()));
        return selected;
    }

    /**
     * Creates or updates the marker comment when selected deterministic findings exist; removes the
     * marker comment when they no longer exist. Requires token, repository and PR number.
     */
    public static void publish(AIVResult result, Collection<String> gateFilter, Collection<String> ruleFilter,
                               Function<String, String> env) throws IOException, InterruptedException {
        String token = required(env, "GITHUB_TOKEN", "GITHUB_TOKEN is not set");
        String repo = required(env, "GITHUB_REPOSITORY", "GITHUB_REPOSITORY must be owner/repo");
        if (!repo.contains("/")) {
            throw new IllegalStateException("GITHUB_REPOSITORY must be owner/repo");
        }
        int prNumber = GithubPrLabelPublisher.resolvePrNumber(env);
        if (prNumber <= 0) {
            throw new IllegalStateException("Set AIV_GITHUB_PR_NUMBER or run on a pull_request event (GITHUB_EVENT_PATH)");
        }
        int slash = repo.indexOf('/');
        String owner = repo.substring(0, slash);
        String name = repo.substring(slash + 1);
        List<SelectedFinding> selected = select(result, gateFilter, ruleFilter);
        List<NotChecked.Item> notChecked = NotChecked.of(result);
        boolean hasReviewTicket = ReviewDisposition.fromNotices(result.getNotices()).isPresent();
        String base = apiBase(env);
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        List<Long> existing = findMarkerCommentIds(client, base, owner, name, prNumber, token);

        if (selected.isEmpty() && notChecked.isEmpty() && !hasReviewTicket) {
            for (long id : existing) {
                deleteComment(client, base, owner, name, id, token);
            }
            return;
        }
        String body = render(selected, result.getNotices(), notChecked);
        if (existing.isEmpty()) {
            createComment(client, base, owner, name, prNumber, body, token);
            return;
        }
        updateComment(client, base, owner, name, existing.get(0), body, token);
        for (long duplicate : existing.subList(1, existing.size())) {
            deleteComment(client, base, owner, name, duplicate, token);
        }
    }

    /**
     * Rendering plus the audit anchor: when the run appended to a hash-chained audit log, the comment repeats the
     * chain head. GitHub keeps comment edit history, so the head becomes an external anchor a later
     * {@code aiv audit verify --expect-head} can be checked against.
     */
    public static String render(List<SelectedFinding> selected, List<String> notices) {
        return render(selected, notices, List.of());
    }

    /** Rendering with the audit anchor and the parts of the change the run did not check. */
    public static String render(List<SelectedFinding> selected, List<String> notices, List<NotChecked.Item> notChecked) {
        ReviewDisposition review = ReviewDisposition.fromNotices(notices).orElse(null);
        String body = renderBody(selected, notChecked, review);
        for (String n : notices) {
            if (n.startsWith("[AUDIT]")) {
                return body + "\n_Audit anchor:_ `" + n.substring("[AUDIT]".length()).trim() + "`\n";
            }
        }
        return body;
    }

    /** Stable Markdown rendering, deliberately free of AI-authorship claims and model output. */
    public static String render(List<SelectedFinding> selected) {
        return renderBody(selected, List.of(), null);
    }

    /**
     * A short summary a reviewer can read without scrolling (verdict, what was not checked, next step), then
     * every finding inside a collapsed {@code <details>} block.
     */
    static String renderBody(List<SelectedFinding> selected, List<NotChecked.Item> notChecked,
                             ReviewDisposition review) {
        List<SelectedFinding> hard = selected.stream().filter(SelectedFinding::blocksCi).toList();
        List<SelectedFinding> advisory = selected.stream().filter(s -> !s.blocksCi()).toList();
        StringBuilder out = new StringBuilder(MARKER).append("\n")
                .append(review == null ? "## AIV deterministic findings\n\n" : "## AIV review ticket\n\n");
        if (review != null) {
            out.append("**Disposition:** `").append(review.disposition()).append("`  ")
                    .append("**Shape:** `").append(review.shape()).append("`\n\n");
            if (!review.reasons().isEmpty()) {
                out.append("**Why:** ").append(review.reasons().stream().map(
                        GithubPrDeterministicFindingsPublisher::escapeCell)
                        .collect(java.util.stream.Collectors.joining("; "))).append(".\n\n");
            }
        }
        if (hard.isEmpty()) {
            out.append("**Not blocked.**");
        } else {
            out.append("**Blocked** by ").append(count(hard.size(), "hard finding")).append(" in ")
                    .append(gates(hard)).append('.');
        }
        if (!advisory.isEmpty()) {
            out.append(' ').append(count(advisory.size(), "advisory finding")).append(" in ").append(gates(advisory))
                    .append(" need review under repository policy.");
        }
        out.append("\n\n");
        String fixFirst = topIssues(selected);
        if (!fixFirst.isEmpty()) {
            out.append(fixFirst).append('\n');
        }
        if (review != null && review.hiddenFindingCount() > 0) {
            out.append("**Hidden advisory detail:** ").append(review.hiddenFindingCount())
                    .append(" findings remain in JSON/SARIF but are omitted from this ticket for the detected shape.\n\n");
        }
        if (!notChecked.isEmpty()) {
            out.append("**Not checked:** ").append(NotChecked.summary(notChecked))
                    .append(". Review these parts by hand; a pass does not cover them.\n\n");
        }
        out.append("**Next step:** ")
                .append(review != null && !review.nextStep().isBlank() ? review.nextStep()
                        : hard.isEmpty() ? "review the advisory findings" : "fix the hard findings and push again")
                .append(" ")
                .append("Run `aiv explain <gate-or-rule-id>` for local help.\n\n")
                .append("_Evidence only: this comment does **not** determine whether AI authored the change._\n\n");
        if (selected.isEmpty() && notChecked.isEmpty()) {
            return out.toString();
        }
        out.append("<details>\n<summary>All ").append(count(selected.size(), "finding")).append("</summary>\n\n")
                .append("| Severity | Rule | Location | Evidence |\n")
                .append("|---|---|---|---|\n");
        int count = 0;
        for (SelectedFinding s : selected) {
            if (count++ == MAX_FINDINGS) {
                break;
            }
            Finding f = s.finding();
            String severity = s.blocksCi() ? "hard" : "advisory";
            String location = code(f.getFilePath() + ":" + f.getStartLine());
            String rule = code(f.getRuleId());
            out.append("| ").append(severity).append(" | ").append(rule).append(" | ")
                    .append(location).append(" | ").append(escapeCell(f.getMessage())).append(" |\n");
        }
        if (selected.size() > MAX_FINDINGS) {
            out.append("\nShowing the first ").append(MAX_FINDINGS).append(" of ").append(selected.size())
                    .append(" findings. Download AIV JSON or SARIF output for the complete result.\n");
        }
        if (!notChecked.isEmpty()) {
            out.append("\nNot checked:\n\n");
            int shown = Math.min(notChecked.size(), MAX_NOT_CHECKED);
            for (int i = 0; i < shown; i++) {
                out.append("- ").append(escapeCell(NotChecked.describe(notChecked.get(i)))).append('\n');
            }
            if (notChecked.size() > shown) {
                out.append("- ... ").append(notChecked.size() - shown).append(" more in the JSON report\n");
            }
        }
        out.append("\n</details>\n");
        return out.toString();
    }

    /** Rules shown in the top-issues summary; the rest stay in the collapsed table. */
    static final int MAX_TOP_ISSUES = 5;

    /**
     * One row per rule, ranked: hard rules first, then the rules with the most findings, then rule id.
     * A reviewer sees what to fix first without opening a table of 40 rows where one noisy rule repeats.
     * Empty when there is a single finding (the verdict line already says it).
     */
    static String topIssues(List<SelectedFinding> selected) {
        if (selected == null) {
            return "";
        }
        Map<String, List<SelectedFinding>> byRule = new java.util.LinkedHashMap<>();
        for (SelectedFinding s : selected) {
            byRule.computeIfAbsent(s.finding().getRuleId(), k -> new ArrayList<>()).add(s);
        }
        if (selected.size() < 2) {
            return "";
        }
        List<Map.Entry<String, List<SelectedFinding>>> ranked = new ArrayList<>(byRule.entrySet());
        ranked.sort(Comparator.<Map.Entry<String, List<SelectedFinding>>>comparingInt(
                        e -> e.getValue().stream().anyMatch(SelectedFinding::blocksCi) ? 0 : 1)
                .thenComparing(e -> -e.getValue().size())
                .thenComparing(Map.Entry::getKey));
        StringBuilder out = new StringBuilder("**Fix first:**\n\n");
        int shown = Math.min(MAX_TOP_ISSUES, ranked.size());
        for (int i = 0; i < shown; i++) {
            List<SelectedFinding> group = ranked.get(i).getValue();
            boolean hard = group.stream().anyMatch(SelectedFinding::blocksCi);
            List<String> files = group.stream().map(s -> s.finding().getFilePath()).distinct().toList();
            out.append(i + 1).append(". ").append(hard ? "hard" : "advisory").append(' ')
                    .append(code(ranked.get(i).getKey())).append(": ").append(count(group.size(), "finding"))
                    .append(" in ").append(files.stream().limit(3).map(GithubPrDeterministicFindingsPublisher::code)
                            .collect(java.util.stream.Collectors.joining(", ")))
                    .append(files.size() > 3 ? " and " + (files.size() - 3) + " more files" : "").append('\n');
        }
        if (ranked.size() > shown) {
            out.append("\n").append(ranked.size() - shown).append(" more rules in the table below.\n");
        }
        return out.append('\n').toString();
    }

    private static String count(int n, String noun) {
        return n + " " + noun + (n == 1 ? "" : "s");
    }

    private static String gates(List<SelectedFinding> findings) {
        return findings.stream().map(SelectedFinding::gateId).distinct().sorted()
                .map(GithubPrDeterministicFindingsPublisher::code).collect(java.util.stream.Collectors.joining(", "));
    }

    /** IDs of AIV's own marker comments on the PR, oldest first, across every page of comments. */
    private static List<Long> findMarkerCommentIds(HttpClient client, String base, String owner, String name, int pr,
                                                   String token) throws IOException, InterruptedException {
        List<Long> ids = new ArrayList<>();
        for (int page = 1; page <= MAX_COMMENT_PAGES; page++) {
            URI uri = URI.create(base + "/repos/" + owner + "/" + name + "/issues/" + pr + "/comments?per_page="
                    + COMMENTS_PER_PAGE + "&page=" + page);
            HttpResponse<String> response = send(client, HttpRequest.newBuilder(uri).GET(), token);
            if (response.statusCode() != 200) {
                throw new IOException("GitHub issue comments GET returned HTTP " + response.statusCode() + ": " + response.body());
            }
            List<Object> comments = parseComments(response.body());
            ids.addAll(markerCommentIds(comments));
            if (comments.size() < COMMENTS_PER_PAGE) {
                break;
            }
        }
        return ids;
    }

    static List<Object> parseComments(String json) throws IOException {
        try {
            return JsonLite.list(JsonLite.parse(json));
        } catch (IllegalArgumentException e) {
            throw new IOException("GitHub issue comments response is not valid JSON: " + e.getMessage(), e);
        }
    }

    /** Comments whose body starts with {@link #MARKER} and that carry a numeric id. */
    static List<Long> markerCommentIds(List<Object> comments) {
        List<Long> ids = new ArrayList<>();
        for (Object comment : comments) {
            String body = JsonLite.str(JsonLite.get(comment, "body"));
            if (body != null && body.startsWith(MARKER) && JsonLite.get(comment, "id") instanceof Number id) {
                ids.add(id.longValue());
            }
        }
        return ids;
    }

    private static void createComment(HttpClient client, String base, String owner, String name, int pr,
                                      String body, String token) throws IOException, InterruptedException {
        URI uri = URI.create(base + "/repos/" + owner + "/" + name + "/issues/" + pr + "/comments");
        HttpResponse<String> response = send(client, HttpRequest.newBuilder(uri)
                .POST(HttpRequest.BodyPublishers.ofString("{\"body\":\"" + escapeJson(body) + "\"}", StandardCharsets.UTF_8)), token);
        if (response.statusCode() != 201) {
            throw new IOException("GitHub issue comment create returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private static void updateComment(HttpClient client, String base, String owner, String name, long id,
                                      String body, String token) throws IOException, InterruptedException {
        URI uri = URI.create(base + "/repos/" + owner + "/" + name + "/issues/comments/" + id);
        HttpResponse<String> response = send(client, HttpRequest.newBuilder(uri)
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"body\":\"" + escapeJson(body) + "\"}", StandardCharsets.UTF_8)), token);
        if (response.statusCode() != 200) {
            throw new IOException("GitHub issue comment update returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private static void deleteComment(HttpClient client, String base, String owner, String name, long id,
                                      String token) throws IOException, InterruptedException {
        URI uri = URI.create(base + "/repos/" + owner + "/" + name + "/issues/comments/" + id);
        HttpResponse<String> response = send(client, HttpRequest.newBuilder(uri).DELETE(), token);
        if (response.statusCode() != 204 && response.statusCode() != 404) {
            throw new IOException("GitHub issue comment delete returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder builder, String token)
            throws IOException, InterruptedException {
        return client.send(builder.timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("Content-Type", "application/json")
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    static boolean matches(List<String> filter, String value) {
        if (filter.isEmpty()) {
            return true;
        }
        String candidate = value == null ? "" : value.toLowerCase(Locale.ROOT);
        for (String configured : filter) {
            if (configured.endsWith(".*")) {
                if (candidate.startsWith(configured.substring(0, configured.length() - 1))) {
                    return true;
                }
            } else if (candidate.equals(configured)) {
                return true;
            }
        }
        return false;
    }

    static List<String> normalize(Collection<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream().filter(v -> v != null && !v.isBlank())
                .map(v -> v.trim().toLowerCase(Locale.ROOT)).distinct().sorted().toList();
    }

    static String apiBase(Function<String, String> env) {
        String configured = System.getProperty(API_BASE_PROPERTY);
        if (configured == null || configured.isBlank()) {
            configured = env.apply("AIV_GITHUB_FINDINGS_API_BASE");
        }
        if (configured == null || configured.isBlank()) {
            return "https://api.github.com";
        }
        String trimmed = configured.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    static String escapeCell(String text) {
        return (text == null ? "" : text).replace("|", "\\|").replace("\n", "<br>").replace("\r", "");
    }

    static String code(String text) {
        return "`" + (text == null ? "" : text).replace("`", "'") + "`";
    }

    static String escapeJson(String text) {
        return (text == null ? "" : text).replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static String required(Function<String, String> env, String key, String message) {
        String value = env.apply(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(message);
        }
        return value.trim();
    }
}
