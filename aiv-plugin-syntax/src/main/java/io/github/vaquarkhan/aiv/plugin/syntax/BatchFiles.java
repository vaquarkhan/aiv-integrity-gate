/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks many sources with one toolchain process instead of one process per file. A pull request with
 * thousands of Go or Python files (prometheus/prometheus#19024 changed 10,099) spent its whole time budget
 * starting processes.
 *
 * <p>Sources are written to a temporary folder as {@code f00000.ext, f00001.ext, ...}; the tool reports
 * broken files by that name. A batch that cannot be read back with certainty (tool crashed, diagnostics
 * truncated, non-zero exit with no recognizable error line) returns {@code null} and the caller checks that
 * batch one file at a time, so batching can only make a run faster, never change a verdict.
 */
final class BatchFiles {

    /** Files per process. Bounds the diagnostic volume so the 1 MB stderr cap is not reached in practice. */
    static final int BATCH_SIZE = 200;
    static final String TRUNCATED = "[diagnostic truncated]";
    private static final Pattern NAME = Pattern.compile("f(\\d{5})\\.");

    private BatchFiles() {
    }

    /** One tool run over a folder. */
    @FunctionalInterface
    interface Tool {
        CommandExecutor.ExecResult run(Path folder) throws Exception;
    }

    /**
     * @param errorLine matches one diagnostic line; group 1 is the file name, group 2 the line, group 3 the text
     * @param okExit    true when this exit code means the tool itself ran normally
     */
    static List<ValidationResult> validateAll(List<String> sources, String extension, Tool tool, Pattern errorLine,
                                              java.util.function.IntPredicate okExit, String toolName,
                                              Function<String, ValidationResult> single) {
        List<ValidationResult> out = new ArrayList<>(sources.size());
        for (int from = 0; from < sources.size(); from += BATCH_SIZE) {
            List<String> chunk = sources.subList(from, Math.min(sources.size(), from + BATCH_SIZE));
            List<ValidationResult> batch = chunk.size() < 2 ? null
                    : batch(chunk, extension, tool, errorLine, okExit, toolName);
            if (batch == null) {
                for (String source : chunk) {
                    out.add(single.apply(source));
                }
            } else {
                out.addAll(batch);
            }
        }
        return out;
    }

    static List<ValidationResult> batch(List<String> sources, String extension, Tool tool, Pattern errorLine,
                                        java.util.function.IntPredicate okExit, String toolName) {
        Path folder = null;
        try {
            folder = Files.createTempDirectory("aiv-syntax-batch-");
            for (int i = 0; i < sources.size(); i++) {
                Files.writeString(folder.resolve(String.format("f%05d%s", i, extension)), sources.get(i),
                        StandardCharsets.UTF_8);
            }
            CommandExecutor.ExecResult result = tool.run(folder);
            List<ValidationResult> out = new ArrayList<>(sources.size());
            if (!result.available()) {
                for (int i = 0; i < sources.size(); i++) {
                    out.add(ValidationResult.skipped(toolName + " validator unavailable: " + result.stderr()));
                }
                return out;
            }
            String stderr = result.stderr() == null ? "" : result.stderr();
            if (!okExit.test(result.exitCode()) || stderr.contains(TRUNCATED)) {
                return null;
            }
            ValidationResult[] failed = new ValidationResult[sources.size()];
            boolean any = false;
            for (String line : stderr.split("\\R")) {
                Matcher m = errorLine.matcher(line);
                if (!m.find()) {
                    continue;
                }
                Matcher name = NAME.matcher(m.group(1));
                if (!name.find()) {
                    continue;
                }
                int index = Integer.parseInt(name.group(1));
                if (index < failed.length && failed[index] == null) {
                    failed[index] = ValidationResult.fail(parseInt(m.group(2)), m.group(3).trim());
                    any = true;
                }
            }
            if (result.exitCode() != 0 && !any) {
                return null; // the tool reported a problem we could not attribute to a file
            }
            for (ValidationResult r : failed) {
                out.add(r == null ? ValidationResult.ok() : r);
            }
            return out;
        } catch (Exception cannotBatch) {
            return null;
        } finally {
            deleteTree(folder);
        }
    }

    static Integer parseInt(String text) {
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    static void deleteTree(Path folder) {
        if (folder == null) {
            return;
        }
        try (java.util.stream.Stream<Path> files = Files.list(folder)) {
            files.forEach(BatchFiles::deleteQuietly);
        } catch (IOException ignored) {
            // best-effort cleanup
        }
        deleteQuietly(folder);
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException locked) {
            path.toFile().deleteOnExit();
        }
    }
}
