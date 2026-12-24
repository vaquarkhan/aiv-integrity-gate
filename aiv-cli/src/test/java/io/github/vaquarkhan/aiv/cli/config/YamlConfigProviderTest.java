/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli.config;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Vaquar Khan
 */
class YamlConfigProviderTest {

    @Test
    void getConfigWhenFileMissingReturnsDefault() {
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(Path.of("/nonexistent"));
        assertNotNull(config);
        assertFalse(config.getGates().isEmpty());
        assertEquals(1, config.getSchemaVersion());
    }

    @Test
    void getConfigWhenFileIsEmptyReturnsDefault(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), "");
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertFalse(config.getGates().isEmpty());
    }

    @Test
    void missingGatesKeyReturnsDefaultGates(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), "global: {}\n");
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertFalse(config.getGates().isEmpty());
    }

    @Test
    void topLevelCoveragePolicyReachesTheGlobalConfig() {
        AIVConfig config = new YamlConfigProvider().parse("""
            coverage_policy:
              require_fully_checked: true
              allow_not_checked:
                - rule: syntax.unverified
                  paths: ["ui/**/*.tsx"]
                  reason: checked by the project tsc job
            gates:
              - id: syntax
                enabled: true
            """);
        var policy = io.github.vaquarkhan.aiv.core.CoveragePolicy.parse(config.getGlobalConfig().get("coverage_policy"));
        assertTrue(policy.requireFullyChecked());
        assertEquals(List.of(new io.github.vaquarkhan.aiv.core.CoveragePolicy.Allowance("syntax.unverified",
                List.of("ui/**/*.tsx"), "checked by the project tsc job")), policy.allowances());
    }

    @Test
    void getConfigLoadsYaml(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            gates:
              - id: density
                enabled: false
                config:
                  ldr_threshold: 0.3
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertEquals(1, config.getGates().size());
        assertFalse(config.getGates().get(0).isEnabled());
        Object ldr = config.getGates().get(0).getConfig().get("ldr_threshold");
        assertNotNull(ldr);
        assertEquals(0.3, ((Number) ldr).doubleValue(), 0.01);
    }

    @Test
    void mergesTopLevelExcludePathsIntoGlobal(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            exclude_paths: ["**/generated/**"]
            gates: []
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertTrue(config.getExcludePaths().contains("**/generated/**"));
    }

    @Test
    void globalExcludePathsTakesPrecedenceOverTopLevel(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            exclude_paths: ["**/generated/**"]
            global:
              exclude_paths: ["**/keep/**"]
            gates: []
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertFalse(config.getExcludePaths().contains("**/generated/**"));
        assertTrue(config.getExcludePaths().contains("**/keep/**"));
    }

    @Test
    void emptyGatesListReturnsDefaults(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), "gates: []\n");
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertTrue(config.getGates().size() >= 1);
    }

    @Test
    void gateEnabledDefaultsToFalseWhenMissingAndNullConfigBecomesEmpty(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            gates:
              - id: density
                config: null
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertEquals(1, config.getGates().size());
        assertFalse(config.getGates().get(0).isEnabled());
        assertNotNull(config.getGates().get(0).getConfig());
        assertTrue(config.getGates().get(0).getConfig().isEmpty());
    }

    @Test
    void gateEnabledTrueWithNullConfig(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            gates:
              - id: density
                enabled: true
                config: null
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertEquals(1, config.getGates().size());
        assertTrue(config.getGates().get(0).isEnabled());
        assertTrue(config.getGates().get(0).getConfig().isEmpty());
    }

    @Test
    void topLevelFailFastIsLoadedIntoGlobalConfig(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            fail_fast: true
            gates: []
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertTrue(config.isFailFast());
    }

    @Test
    void topLevelAdvisoryLabelConfigIsLoaded(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            advisory_pr_label: aiv:advisory
            advisory_label_gates:
              - design
              - density
            gates: []
            """);
        var config = new YamlConfigProvider().getConfig(dir);
        assertEquals("aiv:advisory", config.getAdvisoryPrLabel().orElseThrow());
        assertEquals(List.of("design", "density"), config.getAdvisoryLabelGates());
    }

    @Test
    void canonicalDeterministicFindingsConfigIsLoaded(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            deterministic_findings_pr_label: aiv:findings
            deterministic_findings_pr_comment: true
            deterministic_findings_label_gates: [security]
            deterministic_findings_label_rules: ["security.*"]
            gates: []
            """);
        var config = new YamlConfigProvider().getConfig(dir);
        assertEquals("aiv:findings", config.getDeterministicFindingsPrLabel().orElseThrow());
        assertTrue(config.isDeterministicFindingsPrCommentEnabled());
        assertEquals(List.of("security"), config.getDeterministicFindingsLabelGates());
        assertEquals(List.of("security.*"), config.getDeterministicFindingsLabelRules());
    }

    @Test
    void topLevelSkipAllowlistIsLoaded(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            skip_allowlist:
              - maintainer@example.com
            gates: []
            """);
        var config = new YamlConfigProvider().getConfig(dir);
        assertEquals(List.of("maintainer@example.com"), config.getSkipAllowlist());
    }

    @Test
    void wrongGlobalTypeThrows(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            global: 123
            gates: []
            """);
        var provider = new YamlConfigProvider();
        assertThrows(IllegalArgumentException.class, () -> provider.getConfig(dir));
    }

    @Test
    void getConfigWithMalformedYamlThrows(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), "gates: [unclosed");
        var provider = new YamlConfigProvider();
        assertThrows(IllegalArgumentException.class, () -> provider.getConfig(dir));
    }

    @Test
    void unsupportedSchemaVersionThrows(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            schema_version: 99
            gates: []
            """);
        var provider = new YamlConfigProvider();
        assertThrows(IllegalArgumentException.class, () -> provider.getConfig(dir));
    }

    @Test
    void schemaVersionMustBeNumeric(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            schema_version: "v1"
            gates: []
            """);
        var provider = new YamlConfigProvider();
        assertThrows(IllegalArgumentException.class, () -> provider.getConfig(dir));
    }

    @Test
    void schemaVersionMustBePositive(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            schema_version: 0
            gates: []
            """);
        var provider = new YamlConfigProvider();
        assertThrows(IllegalArgumentException.class, () -> provider.getConfig(dir));
    }

    @Test
    void supportedSchemaVersionIsAccepted(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            schema_version: 1
            gates: []
            """);
        var provider = new YamlConfigProvider();
        var config = provider.getConfig(dir);
        assertEquals(1, config.getSchemaVersion());
    }

    @Test
    void mergesTopLevelBaselineIntoGlobal(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".aiv"));
        Files.writeString(dir.resolve(".aiv/config.yaml"), """
            baseline: .aiv/baseline.txt
            gates: []
            """);
        var config = new YamlConfigProvider().getConfig(dir);
        assertEquals(".aiv/baseline.txt", config.getGlobalString("baseline").orElseThrow());
    }
}
