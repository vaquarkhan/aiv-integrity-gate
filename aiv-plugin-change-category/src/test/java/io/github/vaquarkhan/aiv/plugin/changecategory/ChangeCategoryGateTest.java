/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.changecategory;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChangeCategoryGateTest {

    @Test
    void serviceLoaderDiscoversGate() {
        boolean found = false;
        for (QualityGate gate : ServiceLoader.load(QualityGate.class)) {
            if ("change-category".equals(gate.getId())) {
                found = true;
            }
        }
        assertTrue(found);
        assertEquals("change-category", new ChangeCategoryGate().getId());
    }

    @Test
    void titlePrefixWinsOverFiles() {
        GateResult result = run(Map.of("pr_title", "feat(api): add export"), file("README.md"));
        assertEquals("change-category.feature", result.getFindings().get(0).getRuleId());
        assertFalse(result.blocksCi());
    }

    @Test
    void fileCompositionWhenTitleHasNoPrefix() {
        assertEquals("docs", ChangeCategoryGate.fromFiles(List.of(file("README.md"))));
        assertEquals("test", ChangeCategoryGate.fromFiles(List.of(file("src/test/java/AppTest.java"))));
        assertEquals("chore-build", ChangeCategoryGate.fromFiles(List.of(file("pom.xml"))));
        assertEquals("source-change", ChangeCategoryGate.fromFiles(List.of(file("src/App.java"), file("pom.xml"))));
        assertEquals("source-change", ChangeCategoryGate.fromFiles(List.of()));
    }

    @Test
    void reviewCategoriesMarkWorthOrDeprioritised() {
        GateResult worth = run(Map.of(
                "pr_title", "fix: restore parser",
                "review_categories", List.of("feature", "fix", "perf")), file("src/App.java"));
        assertTrue(worth.getMessage().contains("worth review"));
        GateResult later = run(Map.of(
                "pr_title", "docs: update readme",
                "review_categories", List.of("feature", "fix")), file("README.md"));
        assertTrue(later.getMessage().contains("deprioritised"));
    }

    @Test
    void prefixesAndBlankTitle() {
        assertEquals("fix", ChangeCategoryGate.fromTitle("fix stuff"));
        assertEquals(null, ChangeCategoryGate.fromTitle("add dag"));
        assertEquals(null, ChangeCategoryGate.fromTitle(" "));
        assertEquals("formatting", ChangeCategoryGate.fromTitle("style: wrap lines"));
        assertEquals("chore-build", ChangeCategoryGate.fromTitle("ci: pin action"));
        assertEquals("refactor", ChangeCategoryGate.fromTitle("refactor: rename"));
        assertEquals("perf", ChangeCategoryGate.fromTitle("perf: cache lookup"));
        assertEquals("test", ChangeCategoryGate.fromTitle("test: cover parser"));
    }

    @Test
    void rejectsBadReviewCategories() {
        assertThrows(IllegalArgumentException.class,
                () -> run(Map.of("review_categories", "fix"), file("a.java")));
        assertThrows(IllegalArgumentException.class,
                () -> run(Map.of("review_categories", List.of(1)), file("a.java")));
    }

    @Test
    void missingGateConfigAndBlankPathsStillLabel() {
        AIVConfig config = new AIVConfig(List.of(), Map.of());
        ChangedFile blank = new ChangedFile(" ", ChangedFile.ChangeType.MODIFIED, "x");
        GateResult result = isolated().evaluate(new AIVContext(
                Paths.get("."), new Diff("main", "HEAD", List.of(blank, file("src/App.java")), ""), config));
        assertEquals("change-category.source-change", result.getFindings().get(0).getRuleId());
        assertEquals(null, ChangeCategoryGate.leadingVerb("add dag"));
        assertEquals(null, ChangeCategoryGate.categoryFor("chorex"));
        assertEquals("feature", ChangeCategoryGate.categoryFor("FEAT"));
        assertEquals("docs", ChangeCategoryGate.categoryFor("doc"));
        assertEquals("chore-build", ChangeCategoryGate.categoryFor("build"));
        assertEquals("test", ChangeCategoryGate.categoryFor("tests"));
        assertEquals("fix", ChangeCategoryGate.fromTitle("fix stuff"));
    }

    @Test
    void configuredTitleBeatsBlankConfig() {
        ChangeCategoryGate blank = isolated();
        assertEquals("feat: x", blank.title(Map.of("pr_title", "feat: x")));
        assertEquals("", blank.title(Map.of("pr_title", " ")));
        ChangeCategoryGate fromEnv = new ChangeCategoryGate(env("fix: restore parser"));
        assertEquals("fix: restore parser", fromEnv.title(Map.of("pr_title", " ")));
        assertEquals("", new ChangeCategoryGate(null).title(Map.of()));
    }

    @Test
    void environmentTitleWinsWhenConfigTitleIsBlank() {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(
                ChangeCategoryGate.ID, true, Map.of("pr_title", " "))), Map.of());
        GateResult result = new ChangeCategoryGate(env("fix: restore parser")).evaluate(new AIVContext(
                Paths.get("."), new Diff("main", "HEAD", List.of(file("src/App.java")), ""), config));
        assertEquals("change-category.fix", result.getFindings().get(0).getRuleId());
    }

    private static ChangeCategoryGate isolated() {
        return new ChangeCategoryGate(key -> null);
    }

    private static Function<String, String> env(String title) {
        return key -> "AIV_PR_TITLE".equals(key) ? title : null;
    }

    private static GateResult run(Map<String, Object> cfg, ChangedFile... files) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(ChangeCategoryGate.ID, true, cfg)), Map.of());
        return isolated().evaluate(
                new AIVContext(Paths.get("."), new Diff("main", "HEAD", List.of(files), ""), config));
    }

    private static ChangedFile file(String path) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, "x\n");
    }
}
