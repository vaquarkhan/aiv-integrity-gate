/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/**
 * Writes a starter {@code .aiv/config.yaml} and {@code .aiv/design-rules.yaml} based on rough language detection.
 *
 * @author Vaquar Khan
 */
public final class InitCommand {
    private static final int DETECTION_MAX_DEPTH = 20;

    private InitCommand() {
    }

    public static int run(Path workspace) throws IOException {
        return run(workspace, null);
    }

    /**
     * @param preset optional preset id ({@code agent-paste-strict}, {@code java-ci}, {@code minimal}, {@code asf}, {@code airflow}, {@code oss-maintainer})
     */
    public static int run(Path workspace, String preset) throws IOException {
        Path dotAiv = workspace.resolve(".aiv");
        Files.createDirectories(dotAiv);
        Path config = dotAiv.resolve("config.yaml");
        if (Files.exists(config)) {
            System.out.println(".aiv/config.yaml already exists - leaving it unchanged.");
            return 0;
        }

        if (preset != null && !preset.isBlank()) {
            return writePreset(workspace, preset.trim(), config, dotAiv);
        }

        Set<String> langs = detectLanguages(workspace);
        String yaml = buildConfigYaml(langs);
        Files.writeString(config, yaml);

        Path design = dotAiv.resolve("design-rules.yaml");
        if (!Files.exists(design)) {
            Files.writeString(design, defaultDesignRules());
            System.out.println("Wrote " + design.toAbsolutePath());
        } else {
            System.out.println("Left existing file unchanged: " + design.toAbsolutePath());
        }

        System.out.println("Wrote " + config.toAbsolutePath());
        return 0;
    }

    private static int writePreset(Path workspace, String preset, Path config, Path dotAiv) throws IOException {
        String resource = "/presets/" + preset + "/config.yaml";
        try (InputStream in = InitCommand.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Unknown preset '" + preset
                        + "'. Known: agent-paste-strict, java-ci, minimal, asf, airflow, oss-maintainer");
            }
            Files.copy(in, config);
        }
        Path design = dotAiv.resolve("design-rules.yaml");
        if (!Files.exists(design)) {
            Files.writeString(design, defaultDesignRules());
            System.out.println("Wrote " + design.toAbsolutePath());
        }
        System.out.println("Wrote " + config.toAbsolutePath() + " (preset: " + preset + ")");
        return 0;
    }

    private static Set<String> detectLanguages(Path workspace) throws IOException {
        Set<String> found = new HashSet<>();
        detectFromBuildFiles(workspace, found);
        Files.walkFileTree(workspace, EnumSet.noneOf(java.nio.file.FileVisitOption.class), DETECTION_MAX_DEPTH,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        String n = file.getFileName().toString().toLowerCase();
                        if (n.endsWith(".java")) found.add("java");
                        else if (n.endsWith(".py")) found.add("python");
                        else if (n.endsWith(".go")) found.add("go");
                        else if (n.endsWith(".rs")) found.add("rust");
                        else if (n.endsWith(".kt") || n.endsWith(".kts")) found.add("kotlin");
                        else if (n.endsWith(".js") || n.endsWith(".ts") || n.endsWith(".tsx") || n.endsWith(".jsx")) {
                            found.add("js");
                        }
                        return found.size() >= 5 ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        String name = dir.getFileName().toString();
                        if ("target".equals(name) || "node_modules".equals(name) || ".git".equals(name)) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
        return found;
    }

    private static void detectFromBuildFiles(Path workspace, Set<String> found) {
        if (Files.exists(workspace.resolve("pom.xml")) || Files.exists(workspace.resolve("build.gradle"))
                || Files.exists(workspace.resolve("build.gradle.kts"))) {
            found.add("java");
        }
        if (Files.exists(workspace.resolve("requirements.txt")) || Files.exists(workspace.resolve("pyproject.toml"))) {
            found.add("python");
        }
        if (Files.exists(workspace.resolve("go.mod"))) {
            found.add("go");
        }
        if (Files.exists(workspace.resolve("Cargo.toml"))) {
            found.add("rust");
        }
        if (Files.exists(workspace.resolve("package.json"))) {
            found.add("js");
        }
    }

    private static String buildConfigYaml(Set<String> langs) {
        double entropy = 4.0;
        StringBuilder sb = new StringBuilder();
        sb.append("# Generated by: java -jar aiv-cli.jar init\n");
        sb.append("# Detected signals: ").append(langs.isEmpty() ? "none (defaults)" : String.join(", ", langs)).append("\n\n");
        sb.append("schema_version: 1\n");
        sb.append("fail_fast: false\n");
        sb.append("# /aiv skip is default-deny: it is only honored for signed commits by these authors.\n");
        sb.append("# skip_allowlist:\n");
        sb.append("#   - maintainer@example.com\n\n");
        sb.append("gates:\n");
        sb.append("  # --- Hard gates: objective, deterministic, reproducible defects on the diff ---\n");
        sb.append("  - id: syntax\n");
        sb.append("    enabled: true\n");
        sb.append("  - id: invariant\n");
        sb.append("    enabled: true\n");
        sb.append("  - id: dependency\n");
        sb.append("    enabled: true\n");
        sb.append("  - id: package-existence\n");
        sb.append("    enabled: true\n");
        sb.append("  - id: security\n");
        sb.append("    enabled: true\n");
        sb.append("  - id: test-adequacy\n");
        sb.append("    enabled: true\n");
        sb.append("  - id: design\n");
        sb.append("    enabled: true\n");
        sb.append("    config:\n");
        sb.append("      rules_path: .aiv/design-rules.yaml\n");
        sb.append("  # --- Soft signals: advisory (severity: warn), never the sole merge block ---\n");
        sb.append("  - id: density\n");
        sb.append("    enabled: true\n");
        sb.append("    severity: warn\n");
        sb.append("    config:\n");
        sb.append("      ldr_threshold: 0.25\n");
        sb.append("      entropy_threshold: ").append(entropy).append("\n");
        sb.append("      refactor_net_loc_threshold: -50\n");
        sb.append("  - id: cohesion\n");
        sb.append("    enabled: true\n");
        sb.append("    severity: warn\n");
        sb.append("  - id: duplication\n");
        sb.append("    enabled: true\n");
        sb.append("    severity: warn\n");
        sb.append("  - id: doc-integrity\n");
        sb.append("    enabled: false\n");
        sb.append("    config:\n");
        sb.append("      rules_path: .aiv/doc-rules.yaml\n");
        sb.append("      auto: true\n");
        return sb.toString();
    }

    private static String defaultDesignRules() {
        return """
                # Starter rules - tighten keywords and forbidden_calls for your codebase
                constraints:
                  - id: no-system-exit
                    keywords: []
                    forbidden_calls: [System.exit]
                    required_calls: []

                  - id: no-ai-generated-markers
                    keywords: []
                    forbidden_calls: ["Generated by AI", "AI-generated", "Generated by ChatGPT", "as an AI language model"]
                    required_calls: []

                  - id: snapshot-expiration
                    keywords: [ExpireSnapshots, expireSnapshots]
                    forbidden_calls: [table.removeSnapshots]
                    required_calls: [ExpireSnapshots]
                """;
    }
}
