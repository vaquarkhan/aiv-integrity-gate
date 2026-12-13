/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.tangled;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TangledChangeGateTest {

    @Test
    void serviceLoaderDiscoversGate() {
        boolean found = false;
        for (QualityGate gate : ServiceLoader.load(QualityGate.class)) {
            if ("tangled-change".equals(gate.getId())) {
                found = true;
            }
        }
        assertTrue(found);
        assertEquals("tangled-change", new TangledChangeGate().getId());
    }

    @Test
    void sourceAndTestStayTogether() {
        assertTrue(run(Map.of(), file("src/App.java"), file("src/test/java/AppTest.java")).isPassed());
    }

    @Test
    void fourCategoriesAreFlagged() {
        GateResult result = run(Map.of(),
                file("src/App.java"),
                file("src/test/java/AppTest.java"),
                file("README.md"),
                file("pom.xml"),
                file(".github/workflows/ci.yml"));
        assertFalse(result.isPassed());
        assertFalse(result.blocksCi());
        assertEquals(TangledChangeGate.RULE, result.getFindings().get(0).getRuleId());
    }

    @Test
    void thresholdIsConfigurableAndBlankPathsAreIgnored() {
        assertTrue(run(Map.of("max_categories", 5),
                file("src/App.java"), file("README.md"), file("pom.xml"), file("config.yml")).isPassed());
        ChangedFile blank = new ChangedFile(" ", ChangedFile.ChangeType.MODIFIED, "x");
        assertTrue(run(Map.of(), blank).isPassed());
    }

    @Test
    void rejectsBadThreshold() {
        assertThrows(IllegalArgumentException.class, () -> run(Map.of("max_categories", 0), file("a.java")));
        assertThrows(IllegalArgumentException.class, () -> run(Map.of("max_categories", "3"), file("a.java")));
    }

    @Test
    void categoriesCoverBuildCiDocsAndConfig() {
        assertEquals("ci", TangledChangeGate.category(".github/workflows/ci.yml"));
        assertEquals("ci", TangledChangeGate.category("Jenkinsfile"));
        assertEquals("docs", TangledChangeGate.category("docs/guide.rst"));
        assertEquals("test", TangledChangeGate.category("pkg/foo_test.go"));
        assertEquals("build", TangledChangeGate.category("Dockerfile"));
        assertEquals("config", TangledChangeGate.category(".aiv/config.yaml"));
        assertEquals("source", TangledChangeGate.category("src/App.java"));
    }

    private static GateResult run(Map<String, Object> cfg, ChangedFile... files) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(TangledChangeGate.ID, true, cfg)), Map.of());
        return new TangledChangeGate().evaluate(
                new AIVContext(Paths.get("."), new Diff("main", "HEAD", List.of(files), ""), config));
    }

    private static ChangedFile file(String path) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, "x\n");
    }
}
