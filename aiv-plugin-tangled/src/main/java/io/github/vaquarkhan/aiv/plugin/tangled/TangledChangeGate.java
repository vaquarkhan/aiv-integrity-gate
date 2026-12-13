/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.tangled;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Advisory split-me signal. Default off. A source-plus-test change stays under the default limit.
 *
 * @author Vaquar Khan
 */
public final class TangledChangeGate implements QualityGate {

    public static final String ID = "tangled-change";
    public static final String RULE = "tangled-change.many-categories";

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        int max = maxCategories(context);
        Set<String> categories = new LinkedHashSet<>();
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            if (file.getPath() != null && !file.getPath().isBlank()) {
                categories.add(category(file.getPath()));
            }
        }
        if (categories.size() <= max) {
            return GateResult.pass(ID);
        }
        String message = categories.size() + " file categories (" + String.join(", ", categories)
                + "); consider splitting this change";
        return GateResult.advisory(ID, message, List.of(Finding.atLine(RULE, "(diff)", 1, message)));
    }

    static String category(String path) {
        String norm = path.replace('\\', '/');
        String lower = norm.toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (lower.startsWith(".github/") || lower.contains("/.github/") || name.equals("jenkinsfile")
                || lower.endsWith(".gitlab-ci.yml")) {
            return "ci";
        }
        if (lower.startsWith("docs/") || lower.contains("/docs/") || name.endsWith(".md")
                || name.endsWith(".rst") || name.endsWith(".adoc")) {
            return "docs";
        }
        if (lower.contains("/test/") || lower.contains("/tests/") || lower.startsWith("test/")
                || lower.startsWith("tests/") || name.contains("test") || name.endsWith("_test.go")
                || name.endsWith(".spec.ts") || name.endsWith(".spec.js")) {
            return "test";
        }
        if (name.equals("pom.xml") || name.endsWith(".gradle") || name.equals("dockerfile")
                || name.startsWith("dockerfile.") || name.equals("makefile") || name.equals("package.json")
                || name.equals("pyproject.toml") || name.equals("setup.py")) {
            return "build";
        }
        if (name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".json")
                || name.endsWith(".toml") || name.endsWith(".ini") || name.endsWith(".properties")
                || lower.startsWith(".aiv/")) {
            return "config";
        }
        return "source";
    }

    private static int maxCategories(AIVContext context) {
        AIVConfig.GateConfig gate = context.getConfig().findGate(ID).orElse(null);
        Object raw = gate == null ? null : gate.getConfig().get("max_categories");
        if (raw == null) {
            return 3;
        }
        if (!(raw instanceof Number number) || number.intValue() < 1) {
            throw new IllegalArgumentException("tangled-change.max_categories must be an integer >= 1");
        }
        return number.intValue();
    }
}
