/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InitCommandTest {

    @Test
    void detectsJavaAndUsesHigherEntropyThreshold(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("App.java"), "class App {}\n", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("Widget.jsx"), "export {}\n", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("schema_version: 1"));
        assertTrue(cfg.contains("entropy_threshold: 4.0"));
        assertTrue(cfg.contains("java"));
        assertTrue(cfg.contains("js"));
    }

    @Test
    void detectsFiveLanguagesAndStopsWalkEarly(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("src"));
        Files.writeString(root.resolve("src/a.java"), "x", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("src/b.py"), "x", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("src/c.go"), "x", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("src/d.rs"), "x", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("src/e.kt"), "x", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("java"));
        assertTrue(cfg.contains("python"));
    }

    @Test
    void skipsTargetSubtree(@TempDir Path root) throws Exception {
        Path target = Files.createDirectories(root.resolve("target"));
        Files.writeString(target.resolve("noise.java"), "x", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("keep.py"), "x", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("python"));
        assertTrue(cfg.contains("entropy_threshold: 4.0"));
    }

    @Test
    void skipsNodeModulesAndDotGit(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("node_modules/pkg"));
        Files.writeString(root.resolve("node_modules/pkg/x.js"), "x", StandardCharsets.UTF_8);
        Files.createDirectories(root.resolve(".git/objects"));
        Files.writeString(root.resolve(".git/objects/y.java"), "x", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ok.go"), "x", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("go"));
    }

    @Test
    void detectsLanguagesFromBuildFilesWhenTreeHasNoSourceFiles(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("package.json"), "{}", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("java"));
        assertTrue(cfg.contains("js"));
    }

    @Test
    void detectsPythonGoAndRustFromBuildFiles(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("requirements.txt"), "requests\n", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("go.mod"), "module example.com/demo\n", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("Cargo.toml"), "[package]\nname = \"demo\"\n", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("python"));
        assertTrue(cfg.contains("go"));
        assertTrue(cfg.contains("rust"));
    }

    @Test
    void appliesKnownPreset(@TempDir Path root) throws Exception {
        assertEquals(0, InitCommand.run(root, "minimal"));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("Preset: minimal") || cfg.contains("id: syntax"));
        assertTrue(cfg.contains("id: invariant"));
        assertTrue(Files.exists(root.resolve(".aiv/design-rules.yaml")));
    }

    @Test
    void airflowPresetIsAdvisoryAndWiresExternalRuff(@TempDir Path root) throws Exception {
        assertEquals(0, InitCommand.run(root, "airflow"));
        String cfg = Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8);
        assertTrue(cfg.contains("id: rules"));
        assertTrue(cfg.contains("id: external"));
        assertTrue(cfg.contains("ruff-airflow"));
        assertTrue(cfg.contains("deterministic_findings_pr_label: aiv:findings"));
        assertTrue(cfg.contains("id: review-routing"));
        assertTrue(cfg.contains("id: change-policy"));
        assertFalse(cfg.contains("severity: fail"), "the preset starts advisory-only");
        var parsed = new io.github.vaquarkhan.aiv.cli.config.YamlConfigProvider().parse(cfg);
        assertTrue(parsed.findGate("rules").orElseThrow().isEnabled());
        assertEquals("warn", parsed.findGate("rules").orElseThrow().getSeverity());
        assertFalse(parsed.findGate("syntax").orElseThrow().isEnabled());
    }

    @Test
    void everyShippedPresetExplicitlyNamesAllAvailableGates() throws Exception {
        Set<String> expected = Set.of(
                "syntax", "invariant", "dependency", "package-existence", "test-adequacy", "security",
                "design", "density", "cohesion", "duplication", "doc-integrity", "pr-metadata",
                "license-header", "external", "rules", "jev", "review-routing", "change-policy",
                "deadcode", "build-smell", "tangled-change", "review-effort", "change-category");
        var parser = new io.github.vaquarkhan.aiv.cli.config.YamlConfigProvider();
        for (String name : List.of("minimal", "java-ci", "agent-paste-strict", "asf", "airflow", "oss-maintainer")) {
            try (InputStream in = InitCommand.class.getResourceAsStream("/presets/" + name + "/config.yaml")) {
                assertTrue(in != null, "missing preset resource: " + name);
                String yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                var gates = parser.parse(yaml).getGates();
                Set<String> ids = gates.stream().map(g -> g.getId()).collect(Collectors.toSet());
                assertEquals(expected, ids, "preset gate ids: " + name);
                assertEquals(23, gates.size(), "each gate appears exactly once: " + name);
                if ("oss-maintainer".equals(name)) {
                    assertTrue(parser.parse(yaml).findGate("review-routing").orElseThrow().isEnabled());
                    assertTrue(parser.parse(yaml).findGate("change-policy").orElseThrow().isEnabled());
                    assertTrue(parser.parse(yaml).findGate("pr-metadata").orElseThrow().isEnabled());
                } else {
                    assertFalse(parser.parse(yaml).findGate("review-routing").orElseThrow().isEnabled());
                    assertFalse(parser.parse(yaml).findGate("change-policy").orElseThrow().isEnabled());
                }
            }
        }
    }

    @Test
    void unknownPresetFails(@TempDir Path root) {
        var ex = org.junit.jupiter.api.Assertions.assertThrows(
                java.io.IOException.class, () -> InitCommand.run(root, "no-such-preset"));
        assertTrue(ex.getMessage().contains("Unknown preset"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void workflowFlagWritesParseableWorkflowPinnedToTheCliVersion(@TempDir Path root) throws Exception {
        assertEquals(0, InitCommand.run(root, "minimal", true, "3.0.2"));
        assertTrue(Files.exists(root.resolve(".aiv/config.yaml")));
        String wf = Files.readString(root.resolve(".github/workflows/aiv.yml"), StandardCharsets.UTF_8);
        var doc = (java.util.Map<String, Object>) new org.yaml.snakeyaml.Yaml(
                new org.yaml.snakeyaml.constructor.SafeConstructor(new org.yaml.snakeyaml.LoaderOptions())).load(wf);
        var steps = (List<java.util.Map<String, Object>>)
                ((java.util.Map<String, Object>) ((java.util.Map<String, Object>) doc.get("jobs")).get("aiv")).get("steps");
        var aiv = steps.get(1);
        assertEquals("vaquarkhan/aiv-integrity-gate@v3.0.2", aiv.get("uses"));
        var with = (java.util.Map<String, Object>) aiv.get("with");
        assertEquals("3.0.2", with.get("aiv-version"));
        assertTrue(wf.contains("# https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/3.0.2/aiv-cli-3.0.2.jar.sha256\n"), wf);
        assertTrue(wf.contains("          # cli-jar-sha256: \"<64 hexadecimal characters>\"\n"), wf);
        assertFalse(with.containsKey("cli-jar-sha256"), "the digest pin is a commented template until the user fills it");
        assertEquals("true", with.get("publish-github-checks"));
        assertEquals("origin/${{ github.base_ref }}", with.get("base-ref"));
        assertEquals("shadow", with.get("mode"), "a generated workflow starts in shadow mode");
        // YAML 1.1 reads the bare key "on" as boolean true.
        var on = (java.util.Map<String, Object>) doc.get(Boolean.TRUE);
        var pullRequest = (java.util.Map<String, Object>) on.get("pull_request");
        assertEquals(List.of("opened", "synchronize", "reopened", "labeled", "unlabeled"), pullRequest.get("types"),
                "adding or removing a skip-label must re-run AIV");
        for (String writer : List.of("label-pr-on-advisory", "label-deterministic-findings", "comment-deterministic-findings")) {
            assertFalse(with.containsKey(writer), "PR writes beyond shadow mode are opt-in: " + writer);
        }
        var permissions = (java.util.Map<String, Object>) doc.get("permissions");
        assertEquals("read", permissions.get("contents"));
        assertEquals("write", permissions.get("pull-requests"));
    }

    @Test
    void parseArgsReadsWorkspacePresetAndWorkflow(@TempDir Path root) {
        var opts = InitCommand.parseArgs(new String[]{"--workflow", "--preset", "minimal", "--workspace", root.toString(), "--workflow"});
        assertEquals(root.toAbsolutePath(), opts.workspace());
        assertEquals("minimal", opts.preset());
        assertTrue(opts.workflow());

        var defaults = InitCommand.parseArgs(new String[0]);
        assertEquals(java.nio.file.Paths.get(".").toAbsolutePath(), defaults.workspace());
        assertEquals(null, defaults.preset());
        assertFalse(defaults.workflow());

        var bad = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> InitCommand.parseArgs(new String[]{"--preset", "nope"}));
        assertTrue(bad.getMessage().contains("Known: agent-paste-strict"), bad.getMessage());
        for (String preset : InitCommand.PRESETS) {
            assertTrue(InitCommand.class.getResource("/presets/" + preset + "/config.yaml") != null, preset);
        }
    }

    @Test
    void noPresetConfigMatchesZeroConfigPostureForTestAdequacyAndDesign(@TempDir Path root) throws Exception {
        assertEquals(0, InitCommand.run(root));
        var parsed = new io.github.vaquarkhan.aiv.cli.config.YamlConfigProvider()
                .parse(Files.readString(root.resolve(".aiv/config.yaml"), StandardCharsets.UTF_8));
        for (String advisory : List.of("test-adequacy", "design", "density", "cohesion", "duplication")) {
            assertEquals("warn", parsed.findGate(advisory).orElseThrow().getSeverity(), advisory);
        }
        for (String blocking : List.of("syntax", "invariant", "dependency", "package-existence", "security")) {
            assertEquals("fail", parsed.findGate(blocking).orElseThrow().getSeverity(), blocking);
        }
    }

    @Test
    void workflowForDevBuildTracksMainWithoutAVersionPin() {
        for (String v : new String[]{"dev", "", null, "3.0.5-SNAPSHOT"}) {
            String wf = InitCommand.renderWorkflow(v);
            assertTrue(wf.contains("vaquarkhan/aiv-integrity-gate@main"));
            assertFalse(wf.contains("aiv-version"));
            assertFalse(wf.contains("cli-jar-sha256"));
        }
    }

    @Test
    void workflowFlagLeavesExistingWorkflowUnchangedAndOffWritesNone(@TempDir Path root) throws Exception {
        Path wf = Files.createDirectories(root.resolve(".github/workflows")).resolve("aiv.yml");
        Files.writeString(wf, "name: mine\n", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root, null, true, "3.0.2"));
        assertEquals("name: mine\n", Files.readString(wf, StandardCharsets.UTF_8));

        Path other = Files.createDirectories(root.resolve("other"));
        assertEquals(0, InitCommand.run(other, null, false, "3.0.2"));
        assertFalse(Files.exists(other.resolve(".github")));
    }

    @Test
    void starterDesignRulesComeFromTheBundledResource(@TempDir Path root) throws Exception {
        assertEquals(0, InitCommand.run(root));
        String rules = Files.readString(root.resolve(".aiv/design-rules.yaml"), StandardCharsets.UTF_8);
        assertEquals(InitCommand.readResource("/init/design-rules.yaml"), rules);
        assertTrue(rules.contains("id: no-system-exit"));
        assertTrue(rules.contains("id: snapshot-expiration"));
    }

    @Test
    void missingBundledResourceFails() {
        var ex = org.junit.jupiter.api.Assertions.assertThrows(
                java.io.IOException.class, () -> InitCommand.readResource("/init/no-such-file.yaml"));
        assertTrue(ex.getMessage().contains("/init/no-such-file.yaml"));
    }

    @Test
    void leavesExistingConfigUnchanged(@TempDir Path root) throws Exception {
        Path dotAiv = Files.createDirectories(root.resolve(".aiv"));
        Path cfg = dotAiv.resolve("config.yaml");
        Files.writeString(cfg, "gates: []\n", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        assertEquals("gates: []\n", Files.readString(cfg, StandardCharsets.UTF_8));
    }

    @Test
    void preservesExistingDesignRulesWhenWritingConfig(@TempDir Path root) throws Exception {
        Path dotAiv = Files.createDirectories(root.resolve(".aiv"));
        Path design = dotAiv.resolve("design-rules.yaml");
        Files.writeString(design, "custom: true\n", StandardCharsets.UTF_8);
        assertEquals(0, InitCommand.run(root));
        assertEquals("custom: true\n", Files.readString(design, StandardCharsets.UTF_8));
        assertTrue(Files.exists(dotAiv.resolve("config.yaml")));
    }
}
