/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates JavaScript / TypeScript with {@code node --check} when Node is available.
 * Missing Node → skip (OK). JSX/TSX without strip-types support → skip (precision-first).
 */
public final class NodeSyntaxValidator implements SourceValidator {

    private static final Pattern LINE = Pattern.compile("(?:Error|error).*?:(\\d+)|:(\\d+)");
    /** Top-level ES module syntax. Node before 22.7 reads a .js file as CommonJS and rejects it. */
    private static final Pattern ESM_SYNTAX = Pattern.compile(
            "(?m)^\\s*(?:import\\s+[\\w{*\"']|export\\s+(?:default\\b|[{*]|const\\b|let\\b|var\\b|function\\b|class\\b|async\\b))");
    /** Syntax Node's {@code --check} rejects even when the file is valid for another toolchain. */
    static final Pattern NODE_UNSUPPORTED_SYNTAX = Pattern.compile(
            "(?m)(?:\\bimport\\s+(?:defer|source)\\b|\\bimport\\.(?:defer|source)\\s*\\("
                    + "|^\\s*@[A-Za-z_$][\\w$]*"
                    + "|(?:^|\\breturn\\b|=>|[=(:,?|&])\\s*<[A-Za-z][\\w:.-]*"
                    + "|</[A-Za-z][\\w:.-]*\\s*>"
                    + "|%[A-Za-z_][A-Za-z0-9_]*\\s*\\()");

    private final CommandExecutor executor;
    private final String nodeCommand;
    private final boolean typescript;
    private final boolean jsx;

    public NodeSyntaxValidator(CommandExecutor executor, boolean typescript, boolean jsx) {
        this(executor, resolveNodeCommand(), typescript, jsx);
    }

    NodeSyntaxValidator(CommandExecutor executor, String nodeCommand, boolean typescript, boolean jsx) {
        this.executor = executor;
        this.nodeCommand = nodeCommand;
        this.typescript = typescript;
        this.jsx = jsx;
    }

    static String resolveNodeCommand() {
        String override = System.getProperty("aiv.node.command");
        return (override != null && !override.isBlank()) ? override.trim() : "node";
    }

    @Override
    public ValidationResult validate(String source) {
        boolean module = ESM_SYNTAX.matcher(source).find();
        String suffix = jsx ? (typescript ? ".tsx" : ".jsx")
                : typescript ? (module ? ".mts" : ".ts") : (module ? ".mjs" : ".js");
        Path tmp = null;
        try {
            tmp = Files.createTempFile("aiv-syntax-", suffix);
            Files.writeString(tmp, source, StandardCharsets.UTF_8);
            List<String> cmd;
            if (typescript || jsx) {
                // Node 22+: strip types; JSX still often fails — unavailable/exit≠0 with strip flag missing → skip
                cmd = List.of(nodeCommand, "--experimental-strip-types", "--check", tmp.toString());
            } else {
                cmd = List.of(nodeCommand, "--check", tmp.toString());
            }
            CommandExecutor.ExecResult result = executor.run(cmd, "");
            if (!result.available()) {
                return ValidationResult.skipped("node validator unavailable: " + result.stderr());
            }
            if (result.exitCode() == 0) {
                return ValidationResult.ok();
            }
            // node --experimental-strip-types is a type ERASER, not a TypeScript parser: it rejects
            // valid but non-erasable TypeScript (enums, parameter properties, some cast and type-guard
            // forms) with ordinary syntax-error text. It therefore cannot tell "invalid syntax" apart
            // from "valid TS I cannot erase", so a non-zero exit on TS/JSX is reported as unverified,
            // never as a hard parse failure. Plain JS uses node --check (a real parser) and still fails.
            String err = result.stderr() == null ? "" : result.stderr();
            if (typescript || jsx) {
                return ValidationResult.skipped(
                        "TypeScript/JSX not verifiable with node strip-types (type eraser, not a parser): "
                                + lastLine(err));
            }
            if (NODE_UNSUPPORTED_SYNTAX.matcher(maskStringsAndComments(source)).find()) {
                return ValidationResult.skipped(
                        "JSX, decorators or a TC39 proposal Node does not parse yet; not verifiable with node --check: "
                                + lastLine(err));
            }
            return ValidationResult.fail(parseLine(err), lastLine(err));
        } catch (Exception e) {
            return ValidationResult.skipped("node validator failed: " + e.getMessage());
        } finally {
            if (tmp != null) {
                bestEffortDelete(tmp);
            }
        }
    }

    /** Package-private for tests. */
    static boolean FORCE_DELETE_FAILURE = false;

    static void bestEffortDelete(Path tmp) {
        try {
            if (FORCE_DELETE_FAILURE) {
                throw new IOException("forced");
            }
            Files.deleteIfExists(tmp);
        } catch (Exception ignored) {
            // best-effort cleanup
        }
    }

    static Integer parseLine(String stderr) {
        if (stderr == null) {
            return null;
        }
        Matcher m = LINE.matcher(stderr);
        Integer found = null;
        while (m.find()) {
            String g = m.group(1) != null ? m.group(1) : m.group(2);
            if (g != null) {
                found = Integer.valueOf(g);
            }
        }
        return found;
    }

    /**
     * Blanks the inside of quoted strings, template literals and comments, keeping line breaks, so HTML
     * held in a string is not read as JSX.
     */
    static String maskStringsAndComments(String source) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                out.append("  ");
                i += 2;
                while (i < source.length() && source.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
                continue;
            }
            if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < source.length()) {
                    char d = source.charAt(i);
                    if (d == '*' && i + 1 < source.length() && source.charAt(i + 1) == '/') {
                        out.append("  ");
                        i += 2;
                        break;
                    }
                    out.append(d == '\n' ? '\n' : ' ');
                    i++;
                }
                continue;
            }
            if (c == '"' || c == '\'' || c == '`') {
                out.append(c);
                i++;
                while (i < source.length()) {
                    char d = source.charAt(i);
                    if (d == '\\' && i + 1 < source.length()) {
                        out.append("  ");
                        i += 2;
                        continue;
                    }
                    if (d == c) {
                        out.append(c);
                        i++;
                        break;
                    }
                    out.append(d == '\n' ? '\n' : ' ');
                    i++;
                }
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** The SyntaxError line when Node printed one, else the last line that is not Node's version banner. */
    static String lastLine(String stderr) {
        if (stderr == null || stderr.isBlank()) {
            return "syntax error";
        }
        String[] lines = stderr.strip().split("\n");
        String last = null;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.contains("SyntaxError")) {
                return line;
            }
            if (!line.isEmpty() && !line.startsWith("Node.js v")) {
                last = line;
            }
        }
        return last != null ? last : lines[lines.length - 1].trim();
    }
}
