/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import io.github.vaquarkhan.aiv.util.JsonLite;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Decides whether a maintainer label skips AIV on the current pull request.
 *
 * <p>The skip is granted only when every fact is verified: the run is a {@code pull_request} or
 * {@code pull_request_target} event, the payload carries the exact label name, the account that applied the label
 * is known (from the {@code labeled} payload or the issue events API), and that account has triage, write,
 * maintain or admin permission. Any missing or unreadable fact refuses the skip, so AIV runs normally.
 */
public final class GithubSkipLabel {

    /** Notice prefix carried by a skipped run's result; the Checks publisher reports such a run as neutral. */
    public static final String NOTICE_PREFIX = "[SKIPPED-BY-LABEL]";

    /** Notice prefix added to a normal run when the label is on the pull request but the skip was refused. */
    public static final String REFUSED_PREFIX = "[SKIP-LABEL-REFUSED]";

    /** Repository roles that may skip AIV. GitHub already requires triage or higher to apply a label. */
    static final Set<String> ALLOWED_ROLES = Set.of("triage", "write", "maintain", "admin");

    static final int MAX_EVENT_PAGES = 10;
    static final int EVENTS_PER_PAGE = 100;

    private GithubSkipLabel() {
    }

    /**
     * @param skip         true when AIV must not evaluate this pull request
     * @param labelPresent true when the configured label is on the pull request (refusals worth reporting)
     */
    public record Decision(boolean skip, boolean labelPresent, String reason, String label, long pullRequest,
                           String headSha, String actor, String actorRole, String eventName, String eventAction) {

        /** Receipt fields for the JSON report, SARIF properties and the audit record. */
        public Map<String, Object> receipt(String timestamp) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("verdict", skip ? "skipped" : "evaluated");
            m.put("reason", reason);
            m.put("label", label);
            m.put("pull_request", pullRequest);
            m.put("head_sha", headSha);
            m.put("actor", actor);
            m.put("actor_role", actorRole);
            m.put("event", eventName);
            m.put("event_action", eventAction);
            m.put("timestamp", timestamp);
            return m;
        }

        /** One line for notices, the Check summary and the console. */
        public String describe() {
            if (skip) {
                return NOTICE_PREFIX + " AIV did not evaluate pull request #" + pullRequest + " at " + headSha
                        + ": label '" + label + "' was applied by @" + actor + " (" + actorRole + ").";
            }
            return REFUSED_PREFIX + " label '" + label + "' is on the pull request but did not skip AIV: " + reason
                    + ". AIV evaluated the change normally.";
        }
    }

    /** Never throws: an error while verifying refuses the skip. */
    public static Decision evaluate(String label, Function<String, String> env) {
        String wanted = label == null ? "" : label.trim();
        String eventName = blankToNull(env.apply("GITHUB_EVENT_NAME"));
        if (wanted.isEmpty()) {
            return refuse(false, "skip-label is not configured", wanted, 0, null, null, eventName, null);
        }
        if (!"pull_request".equals(eventName) && !"pull_request_target".equals(eventName)) {
            return refuse(false, "not a pull_request event (" + eventName + ")", wanted, 0, null, null, eventName, null);
        }
        Object payload;
        try {
            String path = blankToNull(env.apply("GITHUB_EVENT_PATH"));
            if (path == null) {
                return refuse(false, "GITHUB_EVENT_PATH is not set", wanted, 0, null, null, eventName, null);
            }
            payload = JsonLite.parse(Files.readString(Path.of(path), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return refuse(false, "event payload is unreadable (" + e.getMessage() + ")", wanted, 0, null, null,
                    eventName, null);
        }
        String action = JsonLite.str(JsonLite.get(payload, "action"));
        Object number = JsonLite.get(payload, "pull_request", "number");
        String headSha = JsonLite.str(JsonLite.get(payload, "pull_request", "head", "sha"));
        if (!(number instanceof Number n) || headSha == null) {
            return refuse(false, "event payload has no pull_request number and head sha", wanted, 0, headSha, null,
                    eventName, action);
        }
        long pr = n.longValue();
        boolean present = JsonLite.list(JsonLite.get(payload, "pull_request", "labels")).stream()
                .anyMatch(l -> wanted.equals(JsonLite.str(JsonLite.get(l, "name"))));
        if (!present) {
            return refuse(false, "label '" + wanted + "' is not on the pull request", wanted, pr, headSha, null,
                    eventName, action);
        }
        String token = blankToNull(env.apply("GITHUB_TOKEN"));
        String repo = blankToNull(env.apply("GITHUB_REPOSITORY"));
        if (token == null || repo == null || !repo.contains("/")) {
            return refuse(true, "GITHUB_TOKEN and GITHUB_REPOSITORY are needed to verify who applied the label",
                    wanted, pr, headSha, null, eventName, action);
        }
        String actor = "labeled".equals(action) && wanted.equals(JsonLite.str(JsonLite.get(payload, "label", "name")))
                ? JsonLite.str(JsonLite.get(payload, "sender", "login")) : null;
        try {
            if (actor == null) {
                actor = labeler(repo, pr, wanted, token, env);
            }
            if (actor == null) {
                return refuse(true, "could not find who applied the label", wanted, pr, headSha, null, eventName, action);
            }
            String role = role(repo, actor, token, env);
            if (!ALLOWED_ROLES.contains(role)) {
                return new Decision(false, true, "@" + actor + " has role '" + role
                        + "'; triage, write, maintain or admin is required", wanted, pr, headSha, actor, role,
                        eventName, action);
            }
            return new Decision(true, true, "maintainer-label", wanted, pr, headSha, actor, role, eventName, action);
        } catch (IOException | RuntimeException e) {
            return refuse(true, "GitHub API: " + e.getMessage(), wanted, pr, headSha, actor, eventName, action);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refuse(true, "interrupted while verifying the label", wanted, pr, headSha, actor, eventName, action);
        }
    }

    /** Most recent account that applied {@code label}, from the issue events API (oldest first). */
    static String labeler(String repo, long pr, String label, String token, Function<String, String> env)
            throws IOException, InterruptedException {
        String actor = null;
        for (int page = 1; page <= MAX_EVENT_PAGES; page++) {
            List<Object> events = JsonLite.list(JsonLite.parse(get(GithubPrLabelPublisher.apiBase(env) + "/repos/"
                    + repo + "/issues/" + pr + "/events?per_page=" + EVENTS_PER_PAGE + "&page=" + page, token)));
            for (Object e : events) {
                if ("labeled".equals(JsonLite.str(JsonLite.get(e, "event")))
                        && label.equals(JsonLite.str(JsonLite.get(e, "label", "name")))) {
                    actor = JsonLite.str(JsonLite.get(e, "actor", "login"));
                }
            }
            if (events.size() < EVENTS_PER_PAGE) {
                break;
            }
        }
        return actor;
    }

    /** Repository role of {@code user}: {@code role_name} when given (it names triage and maintain), else {@code permission}. */
    static String role(String repo, String user, String token, Function<String, String> env)
            throws IOException, InterruptedException {
        Object body = JsonLite.parse(get(GithubPrLabelPublisher.apiBase(env) + "/repos/" + repo + "/collaborators/"
                + URLEncoder.encode(user, StandardCharsets.UTF_8) + "/permission", token));
        String role = blankToNull(JsonLite.str(JsonLite.get(body, "role_name")));
        return role != null ? role : String.valueOf(JsonLite.get(body, "permission"));
    }

    private static String get(String url, String token) throws IOException, InterruptedException {
        HttpResponse<String> response = GithubPrLabelPublisher.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET()
                .build());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " from " + URI.create(url).getPath());
        }
        return response.body();
    }

    private static Decision refuse(boolean present, String reason, String label, long pr, String headSha, String actor,
                                   String eventName, String action) {
        return new Decision(false, present, reason, label, pr, headSha, actor, null, eventName, action);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
