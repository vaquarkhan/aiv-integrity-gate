/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import com.caoccao.javet.swc4j.Swc4j;
import com.caoccao.javet.swc4j.enums.Swc4jMediaType;
import com.caoccao.javet.swc4j.exceptions.Swc4jCoreException;
import com.caoccao.javet.swc4j.options.Swc4jTranspileOptions;

import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses TypeScript, TSX and JSX in-process with SWC (a compiler front end) through swc4j.
 *
 * <p>Why SWC and why {@code transpile}: measured on 16,223 valid .ts/.tsx/.jsx files from vscode, next.js,
 * excalidraw and n8n, SWC transpile reported 0 errors, while an editor grammar (tree-sitter) reported 305.
 * On 300 files with a seeded syntax break (missing brace or parenthesis, truncated file, stray token,
 * unterminated string) transpile reported 297; SWC's plain {@code parse} recovers from many of those and
 * reported only 206. A hard block needs the first property above all, so this validator blocks only on an
 * error SWC itself labels {@code SyntaxError}.
 *
 * <p>The parser is native code. When the library for this platform is not bundled, cannot be loaded, or
 * reports an ordinary failure, the file is reported as unverified and never as broken. Fatal JVM errors stop
 * the run.
 */
final class SwcSyntaxValidator {

    /** Returns the compiler's error text, or null when the source parses. */
    @FunctionalInterface
    interface Engine {
        String firstError(String source, String kind) throws Exception;
    }

    private static final Pattern POSITION = Pattern.compile(":(\\d+):\\d+\\s*$");
    private final Supplier<Engine> loader;
    private Engine engine;
    private String unavailable;

    SwcSyntaxValidator() {
        this(SwcSyntaxValidator::swc);
    }

    SwcSyntaxValidator(Supplier<Engine> loader) {
        this.loader = loader;
    }

    ValidationResult validate(String lowerPath, String source) {
        Engine parser = engine();
        if (parser == null) {
            return ValidationResult.skipped("TypeScript/JSX parser unavailable on this platform (" + unavailable + ")");
        }
        String error;
        try {
            error = parser.firstError(source, kind(lowerPath));
        } catch (Exception | LinkageError failed) {
            rethrowFatalCause(failed);
            return ValidationResult.skipped("TypeScript/JSX parser failed: " + failed.getClass().getSimpleName());
        }
        if (error == null) {
            return ValidationResult.ok();
        }
        String first = error.strip().split("\\R", 2)[0].trim();
        if (!first.startsWith("SyntaxError")) {
            return ValidationResult.skipped("TypeScript/JSX parser reported a non-syntax problem: " + first);
        }
        return ValidationResult.fail(line(error), first);
    }

    private synchronized Engine engine() {
        if (engine == null && unavailable == null) {
            try {
                engine = loader.get();
            } catch (Exception | LinkageError cannotLoad) {
                rethrowFatalCause(cannotLoad);
                unavailable = cannotLoad.getClass().getSimpleName();
            }
        }
        return engine;
    }

    /** Native loading and initialization can wrap a fatal JVM error in another exception. */
    @SuppressWarnings("removal")
    private static void rethrowFatalCause(Throwable failed) {
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable current = failed; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            if (current instanceof ThreadDeath fatal) {
                throw fatal;
            }
        }
    }

    /** tsx, jsx, mts, cts, dts or ts, from the lower-cased path. */
    static String kind(String lowerPath) {
        if (lowerPath.endsWith(".tsx")) {
            return "tsx";
        }
        if (lowerPath.endsWith(".jsx")) {
            return "jsx";
        }
        if (lowerPath.endsWith(".mts")) {
            return "mts";
        }
        if (lowerPath.endsWith(".cts")) {
            return "cts";
        }
        return lowerPath.endsWith(".d.ts") ? "dts" : "ts";
    }

    static Integer line(String error) {
        Matcher m = POSITION.matcher(error.strip());
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    static Swc4jMediaType mediaType(String kind) {
        return switch (kind) {
            case "tsx" -> Swc4jMediaType.Tsx;
            case "jsx" -> Swc4jMediaType.Jsx;
            case "mts" -> Swc4jMediaType.Mts;
            case "cts" -> Swc4jMediaType.Cts;
            case "dts" -> Swc4jMediaType.Dts;
            default -> Swc4jMediaType.TypeScript;
        };
    }

    /** Loads the native library; throws when this platform has none. */
    static Engine swc() {
        Swc4j swc = new Swc4j();
        return (source, kind) -> {
            try {
                swc.transpile(source, new Swc4jTranspileOptions().setMediaType(mediaType(kind)));
                return null;
            } catch (Swc4jCoreException syntax) {
                return String.valueOf(syntax.getMessage());
            }
        };
    }
}
