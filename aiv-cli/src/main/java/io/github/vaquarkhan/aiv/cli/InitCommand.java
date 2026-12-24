/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Writes a starter {@code .aiv/config.yaml} and {@code .aiv/design-rules.yaml} based on rough language detection.
 *
 * @author Vaquar Khan
 */
public final class InitCommand {
    private static final int DETECTION_MAX_DEPTH = 20;
    static final String USAGE = "Usage: aiv init [--workspace <dir>] [--preset <name>] [--workflow]";
    static final List<String> PRESETS = List.of("agent-paste-strict", "java-ci", "minimal", "asf", "airflow", "oss-maintainer");

    private InitCommand() {
    }

    /** Parsed {@code aiv init} arguments. */
    record Options(Path workspace, String preset, boolean workflow) {
    }

    /**
     * Strict parsing, matching the gate and verify parsers: an unknown option, a missing value, a repeated
     * {@code --workspace} or {@code --preset}, or an unknown preset is a setup error.
     */
    static Options parseArgs(String[] args) {
        String workspace = null;
        String preset = null;
        boolean workflow = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--workflow" -> workflow = true;
                case "--workspace" -> {
                    if (workspace != null) {
                        throw new IllegalArgumentException("--workspace given more than once");
                    }
                    workspace = value(args, ++i, arg);
                }
                case "--preset" -> {
                    if (preset != null) {
                        throw new IllegalArgumentException("--preset given more than once");
                    }
                    preset = value(args, ++i, arg);
                    if (!PRESETS.contains(preset)) {
                        throw new IllegalArgumentException("Unknown preset '" + preset + "'. Known: " + String.join(", ", PRESETS));
                    }
                }
                default -> throw new IllegalArgumentException("Unknown option or argument for init: " + arg);
            }
        }
        return new Options(Paths.get(workspace == null ? "." : workspace).toAbsolutePath(), preset, workflow);
    }

    private static String value(String[] args, int i, String option) {
        if (i >= args.length || args[i].isBlank() || args[i].startsWith("--")) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[i];
    }

    public static int run(Path workspace) throws IOException {
        return run(workspace, null);
    }

    /**
     * @param preset optional preset id ({@code agent-paste-strict}, {@code java-ci}, {@code minimal}, {@code asf}, {@code airflow}, {@code oss-maintainer})
     */
    public static int run(Path workspace, String preset) throws IOException {
        return writeConfig(workspace, preset);
    }

    /**
     * Same as {@link #run(Path, String)}, and with {@code workflow} also writes a starter
     * {@code .github/workflows/aiv.yml} pinned to {@code cliVersion}. Existing files are never overwritten.
     */
    public static int run(Path workspace, String preset, boolean workflow, String cliVersion) throws IOException {
        int rc = writeConfig(workspace, preset);
        if (workflow) {
            writeWorkflow(workspace, cliVersion);
        }
        return rc;
    }

    private static void writeWorkflow(Path workspace, String cliVersion) throws IOException {
        Path wf = workspace.resolve(".github").resolve("workflows").resolve("aiv.yml");
        if (Files.exists(wf)) {
            System.out.println(".github/workflows/aiv.yml already exists - leaving it unchanged.");
            return;
        }
        Files.createDirectories(wf.getParent());
        Files.writeString(wf, renderWorkflow(cliVersion));
        System.out.println("Wrote " + wf.toAbsolutePath());
    }

    static String renderWorkflow(String cliVersion) {
        boolean released = cliVersion != null && !cliVersion.isBlank() && !"dev".equals(cliVersion)
                && !cliVersion.endsWith("-SNAPSHOT");
        String ref = released ? "v" + cliVersion : "main";
        String versionLine = released
                ? "          aiv-version: \"" + cliVersion + "\"\n"
                + "          # To pin the downloaded JAR, uncomment and paste the digest from\n"
                + "          # https://repo1.maven.org/maven2/io/github/vaquarkhan/aiv-cli/" + cliVersion
                + "/aiv-cli-" + cliVersion + ".jar.sha256\n"
                + "          # cli-jar-sha256: \"<64 hexadecimal characters>\"\n"
                : "";
        return """
                # Generated by: java -jar aiv-cli.jar init --workflow
                # For production, replace the tag below with the full commit SHA of that release.
                #
                # Shadow mode: AIV posts one findings comment and labels advisory PRs, but never fails the
                # build on findings. When the findings match what your reviewers would ask for, set
                # mode: gate and make the AIV check required in branch protection.
                name: AIV

                on:
                  pull_request:
                    # labeled and unlabeled re-run AIV when a maintainer adds or removes a skip-label.
                    types: [opened, synchronize, reopened, labeled, unlabeled]

                permissions:
                  contents: read
                  checks: write
                  # Shadow mode writes one comment and the advisory label. Remove if you switch to gate
                  # mode without comments or labels.
                  pull-requests: write

                jobs:
                  aiv:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v7
                        with:
                          fetch-depth: 0

                      - name: Run AIV
                        uses: vaquarkhan/aiv-integrity-gate@%s
                        with:
                          mode: shadow
                          base-ref: origin/${{ github.base_ref }}
                %s          publish-github-checks: "true"
                          output-json: aiv-report.json
                          output-sarif: aiv-results.sarif

                      # Optional, needs code scanning enabled: shows findings in the Security tab.
                      # - uses: github/codeql-action/upload-sarif@v3
                      #   if: always()
                      #   with:
                      #     sarif_file: aiv-results.sarif
                """.formatted(ref, versionLine);
    }

    private static int writeConfig(Path workspace, String preset) throws IOException {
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
                throw new IOException("Unknown preset '" + preset + "'. Known: " + String.join(", ", PRESETS));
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
        sb.append("# /aiv skip is never honored; every attempt is reported as [SKIP-IGNORED].\n\n");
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
        sb.append("  # --- Advisory (severity: warn): shown for review, never the sole merge block ---\n");
        sb.append("  - id: test-adequacy\n");
        sb.append("    enabled: true\n");
        sb.append("    severity: warn\n");
        sb.append("  - id: design\n");
        sb.append("    enabled: true\n");
        sb.append("    severity: warn\n");
        sb.append("    config:\n");
        sb.append("      rules_path: .aiv/design-rules.yaml\n");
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

    private static String defaultDesignRules() throws IOException {
        return readResource("/init/design-rules.yaml");
    }

    static String readResource(String resource) throws IOException {
        try (InputStream in = InitCommand.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Missing bundled resource " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
