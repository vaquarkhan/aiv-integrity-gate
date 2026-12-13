/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.changecategory;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Advisory change category. Default off. A conventional title wins; otherwise file composition decides.
 * {@code review_categories} marks the category worth review or deprioritised. The gate never closes a change.
 *
 * @author Vaquar Khan
 */
public final class ChangeCategoryGate implements QualityGate {

    public static final String ID = "change-category";
    private static final Pattern PREFIX = Pattern.compile(
            "(?i)^(feat|feature|fix|docs|doc|chore|ci|build|refactor|perf|test|tests|style)(?:\\([^)]*\\))?:");

    private final Function<String, String> env;

    /** Production constructor: reads a blank config title from the process environment. */
    public ChangeCategoryGate() {
        this(System::getenv);
    }

    /** Package-private seam so tests can inject environment lookups. */
    ChangeCategoryGate(Function<String, String> env) {
        this.env = env == null ? key -> null : env;
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Map<String, Object> cfg = context.getConfig().findGate(ID)
                .map(AIVConfig.GateConfig::getConfig)
                .orElse(Map.of());
        String title = title(cfg);
        String category = fromTitle(title);
        if (category == null) {
            category = fromFiles(context.getDiff().getChangedFiles());
        }
        String worth = worth(cfg, category);
        String message = category + worth;
        return GateResult.advisory(ID, message,
                List.of(Finding.atLine("change-category." + category, "(diff)", 1, message)));
    }

    String title(Map<String, Object> cfg) {
        Object configured = cfg.get("pr_title");
        if (configured instanceof String text && !text.isBlank()) {
            return text;
        }
        String value = env.apply("AIV_PR_TITLE");
        return value == null ? "" : value;
    }

    static String fromTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String trimmed = title.trim();
        Matcher matcher = PREFIX.matcher(trimmed);
        String verb = matcher.find() ? matcher.group(1) : leadingVerb(trimmed);
        if (verb == null) {
            return null;
        }
        return categoryFor(verb);
    }

    static String categoryFor(String verb) {
        String key = verb.toLowerCase(Locale.ROOT);
        if (key.equals("feat") || key.equals("feature")) {
            return "feature";
        }
        if (key.equals("fix")) {
            return "fix";
        }
        if (key.equals("docs") || key.equals("doc")) {
            return "docs";
        }
        if (key.equals("chore") || key.equals("ci") || key.equals("build")) {
            return "chore-build";
        }
        if (key.equals("refactor")) {
            return "refactor";
        }
        if (key.equals("perf")) {
            return "perf";
        }
        if (key.equals("test") || key.equals("tests")) {
            return "test";
        }
        if (key.equals("style")) {
            return "formatting";
        }
        return null;
    }

    /** Demo titles such as "fix stuff" have no colon. A leading category verb still counts. */
    static String leadingVerb(String title) {
        Matcher matcher = Pattern.compile(
                "(?i)^(feat|feature|fix|docs|doc|chore|ci|build|refactor|perf|test|tests|style)\\b")
                .matcher(title);
        return matcher.find() ? matcher.group(1) : null;
    }

    static String fromFiles(List<ChangedFile> files) {
        Set<String> kinds = new LinkedHashSet<>();
        for (ChangedFile file : files) {
            if (file.getPath() != null && !file.getPath().isBlank()) {
                kinds.add(kind(file.getPath()));
            }
        }
        if (kinds.size() == 1) {
            return kinds.iterator().next();
        }
        return "source-change";
    }

    static String kind(String path) {
        String lower = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (lower.startsWith("docs/") || name.endsWith(".md") || name.endsWith(".rst")) {
            return "docs";
        }
        if (lower.contains("/test/") || lower.startsWith("tests/") || name.contains("test")) {
            return "test";
        }
        if (name.equals("pom.xml") || name.endsWith(".gradle") || name.equals("dockerfile")
                || lower.startsWith(".github/") || name.endsWith(".yml") || name.endsWith(".yaml")) {
            return "chore-build";
        }
        return "source-change";
    }

    static String worth(Map<String, Object> cfg, String category) {
        Object raw = cfg.get("review_categories");
        if (raw == null) {
            return "";
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("change-category.review_categories must be a list");
        }
        List<String> wanted = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException("change-category.review_categories entries must be strings");
            }
            wanted.add(text);
        }
        return wanted.contains(category) ? " - worth review" : " - deprioritised";
    }
}
