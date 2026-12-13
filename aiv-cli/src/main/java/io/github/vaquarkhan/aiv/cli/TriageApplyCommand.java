/*
 * Copyright 2026 Vaquar Khan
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Applies only label proposals from an {@code aiv-triage-result/1} file. Requires
 * {@code --approve-labels}. Close, draft, rebase and hold actions are reported and skipped.
 */
public final class TriageApplyCommand {

    static final String DEFAULT_API = "https://api.github.com";
    private static final Set<String> LABEL_ACTIONS = Set.of("add-label", "remove-label", "mark-ready");

    @FunctionalInterface
    interface Http {
        HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException;
    }

    static Http HTTP = request -> HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
            .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

    private TriageApplyCommand() {
    }

    public static int run(String[] args, Function<String, String> env) {
        try {
            Args parsed = Args.parse(args);
            String token = env.apply(parsed.tokenEnv());
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException(parsed.tokenEnv() + " is not set");
            }
            Object raw = JsonLite.parse(Files.readString(parsed.input(), StandardCharsets.UTF_8));
            ApplyPlan plan = plan(raw);
            String[] repo = splitRepo(parsed.repo());
            int applied = 0;
            for (LabelAction action : plan.labels()) {
                ensureLabel(parsed.apiBase(), repo[0], repo[1], action.label(), token);
                if ("remove-label".equals(action.action())) {
                    removeLabel(parsed.apiBase(), repo[0], repo[1], action.number(), action.label(), token);
                } else {
                    addLabel(parsed.apiBase(), repo[0], repo[1], action.number(), action.label(), token);
                }
                applied++;
            }
            System.out.println("AIV triage apply: applied " + applied + " label action(s); skipped "
                    + plan.skipped() + " non-label action(s); close/draft were not applied");
            return 0;
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("AIV triage error: " + e.getMessage());
            return 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("AIV triage error: interrupted");
            return 2;
        }
    }

    @SuppressWarnings("unchecked")
    static ApplyPlan plan(Object raw) {
        if (!(raw instanceof Map<?, ?> root)) {
            throw new IllegalArgumentException("apply input must be an aiv-triage-result/1 object");
        }
        if (!TriageCommand.RESULT_SCHEMA.equals(String.valueOf(root.get("schema_version")))) {
            throw new IllegalArgumentException("apply input schema_version must be " + TriageCommand.RESULT_SCHEMA);
        }
        Object decisions = root.get("decisions");
        if (!(decisions instanceof List<?> list)) {
            throw new IllegalArgumentException("apply input must contain decisions");
        }
        List<LabelAction> labels = new java.util.ArrayList<>();
        int skipped = 0;
        for (Object decision : list) {
            if (!(decision instanceof Map<?, ?> d)) {
                throw new IllegalArgumentException("apply decisions must be objects");
            }
            Object number = d.get("number");
            if (!(number instanceof Number n) || n.longValue() < 1) {
                throw new IllegalArgumentException("apply decision number must be a positive integer");
            }
            Object proposals = d.get("proposals");
            if (!(proposals instanceof List<?> props)) {
                continue;
            }
            for (Object proposal : props) {
                if (!(proposal instanceof Map<?, ?> p)) {
                    throw new IllegalArgumentException("apply proposals must be objects");
                }
                String action = String.valueOf(p.get("action"));
                if (!LABEL_ACTIONS.contains(action)) {
                    skipped++;
                    continue;
                }
                Object evidence = p.get("evidence");
                String label = evidence instanceof Map<?, ?> ev && ev.get("label") != null
                        ? String.valueOf(ev.get("label")).trim() : "";
                if (label.isEmpty()) {
                    throw new IllegalArgumentException("label proposal is missing evidence.label");
                }
                labels.add(new LabelAction(n.longValue(), action, label));
            }
        }
        return new ApplyPlan(List.copyOf(labels), skipped);
    }

    private static void ensureLabel(String api, String owner, String repo, String label, String token)
            throws IOException, InterruptedException {
        String body = "{\"name\":\"" + label.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        HttpResponse<String> response = send(api + "/repos/" + owner + "/" + repo + "/labels", token, "POST", body);
        int code = response.statusCode();
        if (code != 201 && code != 422 && (code < 200 || code >= 300)) {
            throw new IOException("GitHub create label returned HTTP " + code);
        }
    }

    private static void addLabel(String api, String owner, String repo, long number, String label, String token)
            throws IOException, InterruptedException {
        String body = "{\"labels\":[\"" + label.replace("\\", "\\\\").replace("\"", "\\\"") + "\"]}";
        HttpResponse<String> response = send(api + "/repos/" + owner + "/" + repo + "/issues/" + number + "/labels",
                token, "POST", body);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("GitHub add label returned HTTP " + response.statusCode());
        }
    }

    private static void removeLabel(String api, String owner, String repo, long number, String label, String token)
            throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(label, StandardCharsets.UTF_8).replace("+", "%20");
        HttpResponse<String> response = send(api + "/repos/" + owner + "/" + repo + "/issues/" + number
                + "/labels/" + encoded, token, "DELETE", null);
        int code = response.statusCode();
        if (code != 404 && (code < 200 || code >= 300)) {
            throw new IOException("GitHub remove label returned HTTP " + code);
        }
    }

    private static HttpResponse<String> send(String url, String token, String method, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "aiv-triage-apply");
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        }
        return HTTP.send(builder.build());
    }

    private static String[] splitRepo(String repo) {
        int slash = repo.indexOf('/');
        if (slash <= 0 || slash == repo.length() - 1 || repo.indexOf('/', slash + 1) >= 0) {
            throw new IllegalArgumentException("--repo must be owner/name");
        }
        return new String[] {repo.substring(0, slash), repo.substring(slash + 1)};
    }

    record LabelAction(long number, String action, String label) {
    }

    record ApplyPlan(List<LabelAction> labels, int skipped) {
    }

    record Args(Path input, String repo, String tokenEnv, String apiBase) {
        static Args parse(String[] args) {
            if (args.length == 0 || !"apply".equals(args[0])) {
                throw new IllegalArgumentException(TriageSnapshotCommand.usage());
            }
            Path input = null;
            String repo = null, tokenEnv = "GITHUB_TOKEN", apiBase = DEFAULT_API;
            boolean approved = false;
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 1; i < args.length; i++) {
                if ("--approve-labels".equals(args[i])) {
                    if (!seen.add("--approve-labels")) {
                        throw new IllegalArgumentException("Duplicate --approve-labels");
                    }
                    approved = true;
                    continue;
                }
                if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                    throw new IllegalArgumentException("Unknown triage apply option or missing value: " + args[i]);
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
                    case "--input" -> input = Path.of(value);
                    case "--repo" -> repo = value;
                    case "--token-env" -> tokenEnv = value;
                    case "--api-base" -> apiBase = value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
                    default -> throw new IllegalArgumentException("Unknown triage apply option: " + option);
                }
            }
            if (!approved) {
                throw new IllegalArgumentException("triage apply requires --approve-labels; close and draft are never applied");
            }
            if (input == null || repo == null) {
                throw new IllegalArgumentException("triage apply needs --input and --repo");
            }
            return new Args(input.toAbsolutePath(), repo, tokenEnv, apiBase);
        }
    }
}
