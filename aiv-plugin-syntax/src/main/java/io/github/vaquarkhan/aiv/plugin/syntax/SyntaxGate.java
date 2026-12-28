/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;
import io.github.vaquarkhan.aiv.util.JsonLite;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.Node;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Parse-validity pre-gate. Java / YAML / JSON / TypeScript / JSX / TSX in-process; Python / JS / Go via external
 * toolchains when present (skipped when absent — precision-first).
 */
public final class SyntaxGate implements QualityGate {

    private static final JavaParser JAVA_PARSER = new JavaParser(
            new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
    private static final Pattern FIXTURE_DIR = Pattern.compile(
            "(?i)(?:^|/)(?:fixtures?|__fixtures__|testdata|test-data|test_data|__snapshots__|golden|testcases)/");
    private static final Pattern VENDORED_DIR = Pattern.compile("(?i)^deps/|(?:^|/)(?:third[_-]party|vendor)/");
    private static final Pattern OBJECT_ID = Pattern.compile("(?i)^(?:[0-9a-f]{40}|[0-9a-f]{64})$");

    private final SourceValidator pythonValidator;
    private final SourceValidator jsValidator;
    private final SourceValidator tsValidator;
    private final SourceValidator goValidator;
    private final BlobReader blobs;
    /** In-process TypeScript / TSX / JSX parser: (lower-cased path, source). Null keeps the toolchain-only path. */
    private final java.util.function.BiFunction<String, String, ValidationResult> typedParser;

    public SyntaxGate() {
        this(new PythonSyntaxValidator(new ProcessCommandExecutor()),
                new NodeSyntaxValidator(new ProcessCommandExecutor(), false, false),
                new NodeSyntaxValidator(new ProcessCommandExecutor(), true, false),
                new GoSyntaxValidator(new ProcessCommandExecutor()), SyntaxGate::readGitBlob,
                new SwcSyntaxValidator()::validate);
    }

    /** Test hook: python only; other languages treated as OK skip. */
    SyntaxGate(SourceValidator pythonValidator) {
        this(pythonValidator, src -> ValidationResult.ok(), src -> ValidationResult.ok(), src -> ValidationResult.ok());
    }

    SyntaxGate(SourceValidator pythonValidator, SourceValidator jsValidator,
               SourceValidator tsValidator, SourceValidator goValidator) {
        this(pythonValidator, jsValidator, tsValidator, goValidator, SyntaxGate::readGitBlob);
    }

    /** Test hook: inject the base-blob reader so pre-existing parse failures need no git process. */
    SyntaxGate(SourceValidator pythonValidator, SourceValidator jsValidator,
               SourceValidator tsValidator, SourceValidator goValidator, BlobReader blobs) {
        this(pythonValidator, jsValidator, tsValidator, goValidator, blobs, null);
    }

    SyntaxGate(SourceValidator pythonValidator, SourceValidator jsValidator,
               SourceValidator tsValidator, SourceValidator goValidator, BlobReader blobs,
               java.util.function.BiFunction<String, String, ValidationResult> typedParser) {
        this.typedParser = typedParser;
        this.pythonValidator = pythonValidator;
        this.jsValidator = jsValidator;
        this.tsValidator = tsValidator;
        this.goValidator = goValidator;
        this.blobs = blobs == null ? SyntaxGate::readGitBlob : blobs;
    }

    @Override
    public String getId() {
        return "syntax";
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        List<String> failures = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        boolean strictToolchains = context.getConfig().findGate(getId())
                .map(g -> Boolean.TRUE.equals(g.getConfig().get("strict_toolchains"))).orElse(false);
        java.util.Map<ChangedFile, ValidationResult> batched = new java.util.IdentityHashMap<>();
        batch(context.getDiff().getChangedFiles(), ".py", pythonValidator, batched);
        batch(context.getDiff().getChangedFiles(), ".go", goValidator, batched);
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            String content = file.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            ValidationResult vr = batched.containsKey(file) ? batched.get(file)
                    : validateByType(file.getPath().toLowerCase(), content);
            if (vr == null) {
                continue;
            }
            if (vr.skipped()) {
                String msg = file.getPath() + " " + vr.detail();
                skipped.add(msg);
                findings.add(Finding.atLine("syntax.unverified", file.getPath(), 1, msg));
                continue;
            }
            if (vr.valid()) {
                continue;
            }
            String lowerPath = file.getPath().toLowerCase();
            if (isFixturePath(lowerPath) || isVendoredPath(lowerPath)) {
                String msg = file.getPath() + " parse failure in a fixture or vendored tree is not checked";
                skipped.add(msg);
                findings.add(Finding.atLine("syntax.unverified", file.getPath(), 1, msg));
                continue;
            }
            if (failedBeforeChange(context, file)) {
                String msg = file.getPath() + " already did not parse before this change";
                skipped.add(msg);
                findings.add(Finding.atLine("syntax.unverified", file.getPath(), 1, msg));
                continue;
            }
            int line = vr.line() != null ? vr.line() : 1;
            String msg = String.format("Does not parse: %s (%s)", file.getPath(), vr.detail());
            failures.add(msg);
            findings.add(Finding.atLine("syntax.parse", file.getPath(), line, msg));
        }
        if (!failures.isEmpty()) {
            return GateResult.fail(getId(), String.join("\n", failures), findings);
        }
        if (!skipped.isEmpty()) {
            String message = String.join("\n", skipped);
            return strictToolchains ? GateResult.fail(getId(), message, findings)
                    : new GateResult(getId(), true, message, false, findings);
        }
        return GateResult.pass(getId());
    }

    /** Validates every changed file with this extension in one toolchain call (one process per 200 files). */
    private static void batch(List<ChangedFile> files, String extension, SourceValidator validator,
                              java.util.Map<ChangedFile, ValidationResult> out) {
        List<ChangedFile> picked = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        for (ChangedFile file : files) {
            String content = file.getContent();
            if (content != null && !content.isBlank() && file.getPath().toLowerCase().endsWith(extension)) {
                picked.add(file);
                sources.add(content);
            }
        }
        if (picked.size() < 2) {
            return;
        }
        List<ValidationResult> results = validator.validateAll(sources);
        for (int i = 0; i < picked.size(); i++) {
            out.put(picked.get(i), results.get(i));
        }
    }

    private ValidationResult validateByType(String lowerPath, String content) {
        if (lowerPath.endsWith(".java")) {
            if (startsWithHash(content)) {
                return ValidationResult.skipped("hash-prefixed Java-like file is not parsed as Java");
            }
            return validateJava(content);
        }
        if (lowerPath.endsWith(".py")) {
            return pythonValidator.validate(content);
        }
        if (lowerPath.endsWith(".jsx") || lowerPath.endsWith(".tsx")) {
            return typedParser == null ? ValidationResult.skipped("JSX/TSX requires a configured transform")
                    : typedParser.apply(lowerPath, content);
        }
        if (lowerPath.endsWith(".ts") || lowerPath.endsWith(".mts") || lowerPath.endsWith(".cts")) {
            if (typedParser != null) {
                ValidationResult parsed = typedParser.apply(lowerPath, content);
                if (!parsed.skipped()) {
                    return parsed;
                }
            }
            // No in-process parser on this platform: Node's type eraser can confirm a file, never fail it.
            return tsValidator.validate(content);
        }
        if (lowerPath.endsWith(".js") || lowerPath.endsWith(".mjs") || lowerPath.endsWith(".cjs")) {
            return jsValidator.validate(content);
        }
        if (lowerPath.endsWith(".go")) {
            return goValidator.validate(content);
        }
        if (lowerPath.endsWith(".yaml") || lowerPath.endsWith(".yml")) {
            return validateYamlLike(content);
        }
        if (lowerPath.endsWith(".json")) {
            if (isTsConfig(lowerPath)) {
                return ValidationResult.skipped("tsconfig JSON may contain comments and requires a TypeScript parser");
            }
            if (isFixturePath(lowerPath)) {
                return ValidationResult.skipped("JSON fixture is not required to be valid JSON");
            }
            return validateJson(content);
        }
        return null;
    }

    static boolean startsWithHash(String content) {
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (Character.isWhitespace(c) || c == '\uFEFF') {
                continue;
            }
            return c == '#';
        }
        return false;
    }

    /** Fixture trees hold payloads that are deliberately not the language the extension names. */
    static boolean isFixturePath(String lowerPath) {
        String path = lowerPath.replace('\\', '/');
        return FIXTURE_DIR.matcher(path).find();
    }

    /** Vendored trees are upstream code the change did not author. */
    static boolean isVendoredPath(String lowerPath) {
        String path = lowerPath.replace('\\', '/');
        return VENDORED_DIR.matcher(path).find();
    }

    /**
     * True when a modified or renamed file already failed the same validator at the base object.
     * Added files, missing object ids, unreadable bases and bases that parse keep the hard block.
     */
    boolean failedBeforeChange(AIVContext context, ChangedFile file) {
        ChangedFile.ChangeType type = file.getChangeType();
        if (type != ChangedFile.ChangeType.MODIFIED && type != ChangedFile.ChangeType.RENAMED) {
            return false;
        }
        String oldId = file.getOldObjectId();
        if (oldId == null || !OBJECT_ID.matcher(oldId).matches() || oldId.chars().allMatch(c -> c == '0')) {
            return false;
        }
        String base = blobs.read(context.getWorkspace(), oldId);
        if (base == null || base.isBlank()) {
            return false;
        }
        String oldPath = file.getOldPath() != null ? file.getOldPath() : file.getPath();
        ValidationResult before = validateByType(oldPath.toLowerCase(), base);
        return before != null && !before.valid() && !before.skipped();
    }

    /** Test hook: treat the next git blob read as timed out. */
    static boolean blobReadTimeoutForTest;
    /** Test hook: treat the next git blob read as interrupted. */
    static boolean blobReadInterruptForTest;

    static String readGitBlob(Path workspace, String objectId) {
        if (workspace == null || objectId == null) {
            return null;
        }
        try {
            if (blobReadInterruptForTest) {
                throw new InterruptedException("forced blob read interrupt");
            }
            ProcessBuilder pb = new ProcessBuilder("git", "cat-file", "-p", objectId);
            pb.directory(workspace.toFile());
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = pb.start();
            byte[] bytes = process.getInputStream().readAllBytes();
            if (blobReadTimeoutForTest || !process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                return null;
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    @FunctionalInterface
    interface BlobReader {
        String read(Path workspace, String objectId);
    }

    static boolean isTsConfig(String lowerPath) {
        int slash = Math.max(lowerPath.lastIndexOf('/'), lowerPath.lastIndexOf('\\'));
        String name = slash >= 0 ? lowerPath.substring(slash + 1) : lowerPath;
        return name.startsWith("tsconfig") && name.endsWith(".json");
    }

    static ValidationResult validateJava(String content) {
        ParseResult<CompilationUnit> result = JAVA_PARSER.parse(content);
        if (result.isSuccessful()) {
            return ValidationResult.ok();
        }
        String detail = "unparseable";
        if (!result.getProblems().isEmpty()) {
            detail = result.getProblems().get(0).getMessage();
        }
        return ValidationResult.fail(1, detail);
    }

    static ValidationResult validateJson(String content) {
        try {
            JsonLite.parse(content);
            return ValidationResult.ok();
        } catch (IllegalArgumentException parseError) {
            String relaxed = stripJsonComments(content);
            if (!relaxed.equals(content)) {
                try {
                    JsonLite.parse(relaxed);
                    return ValidationResult.skipped(
                            "JSON with comments or trailing commas (JSONC) is valid only for tools that accept it");
                } catch (IllegalArgumentException stillInvalid) {
                    // fall through: invalid even as JSONC
                }
            }
            return ValidationResult.fail(1, parseError.getMessage());
        }
    }

    /**
     * Removes {@code //} and block comments outside strings, and commas that directly precede a
     * closing bracket, turning JSONC (devcontainer.json, editor and formatter configs) into JSON.
     */
    static String stripJsonComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean inString = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < s.length()) {
                    out.append(s.charAt(++i));
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
                out.append(c);
            } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                while (i < s.length() && s.charAt(i) != '\n') {
                    i++;
                }
                out.append('\n');
            } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                i = end < 0 ? s.length() : end + 1;
            } else {
                out.append(c);
            }
        }
        return out.toString().replaceAll(",(\\s*[}\\]])", "$1");
    }

    static ValidationResult validateYamlLike(String content) {
        if (content.contains("{{") || content.contains("{%")) {
            return ValidationResult.skipped("templated YAML/JSON requires rendering before parse validation");
        }
        try {
            // Compose (parse + structure) without constructing objects: application tags such as
            // mkdocs' !ENV or !!python/name: are valid YAML that SafeConstructor would refuse.
            LoaderOptions options = new LoaderOptions();
            options.setTagInspector(tag -> true);
            // composeAll builds the node graph and never expands an alias into a copy: every alias points at the
            // one anchored node, so memory stays linear in the file size. SnakeYAML's default limit of 50 aliases
            // guards object construction (billion laughs); here it only rejected valid files such as Docker
            // Compose files that reuse anchors many times. The 2 MB file cap and the code-point limit still apply.
            options.setMaxAliasesForCollections(Integer.MAX_VALUE);
            Yaml yaml = new Yaml(new SafeConstructor(options));
            for (Node ignored : yaml.composeAll(new StringReader(content))) {
                // drive parse
            }
            return ValidationResult.ok();
        } catch (YAMLException parseError) {
            Integer line = 1;
            if (parseError instanceof MarkedYAMLException marked && marked.getProblemMark() != null) {
                line = marked.getProblemMark().getLine() + 1;
            }
            return ValidationResult.fail(line, parseError.getMessage());
        }
    }
}
