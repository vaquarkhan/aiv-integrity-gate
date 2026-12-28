/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** prometheus/prometheus#19024 (10,099 files): one toolchain process per batch, same verdicts as one per file. */
class BatchSyntaxTest {

    private static final Pattern ERR = Pattern.compile("(\\S+\\.go):(\\S+):\\d+:\\s*(.*)$");

    private static CommandExecutor.ExecResult ran(int exit, String stderr) {
        return new CommandExecutor.ExecResult(exit, stderr, true);
    }

    private static List<ValidationResult> batch(BatchFiles.Tool tool, int n) {
        List<String> sources = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            sources.add("package p" + i);
        }
        return BatchFiles.batch(sources, ".go", tool, ERR, c -> c == 0 || c == 2, "gofmt");
    }

    @Test
    void attributesErrorsToFilesByName() {
        List<Path> seen = new ArrayList<>();
        List<ValidationResult> r = batch(folder -> {
            seen.add(folder);
            assertTrue(Files.isRegularFile(folder.resolve("f00002.go")));
            return ran(2, "C:\\tmp\\x\\f00001.go:7:3: expected ';'\n" + "/tmp/x/f00001.go:9:1: second error ignored\n"
                    + "noise line\n" + "f00009.go:1:1: index outside the batch\n" + "f00002.go:x:1: bad line number\n"
                    + "g00002.go:1:1: no file index\n");
        }, 3);
        assertTrue(r.get(0).valid());
        assertFalse(r.get(1).valid());
        assertEquals(7, r.get(1).line());
        assertEquals("expected ';'", r.get(1).detail());
        assertFalse(r.get(2).valid());
        assertEquals(1, r.get(2).line(), "an unreadable line number falls back to line 1");
        assertFalse(Files.exists(seen.get(0)), "temporary folder removed");
    }

    @Test
    void cleanExitMeansEveryFileParses() {
        List<ValidationResult> r = batch(folder -> ran(0, null), 2);
        assertTrue(r.get(0).valid() && r.get(1).valid());
        assertFalse(r.get(0).skipped());
    }

    @Test
    void missingToolSkipsEveryFileWithOneProcess() {
        List<ValidationResult> r = batch(folder -> new CommandExecutor.ExecResult(-1, "not found", false), 2);
        assertTrue(r.get(0).skipped() && r.get(1).skipped());
        assertTrue(r.get(0).detail().contains("gofmt validator unavailable"));
    }

    @Test
    void uncertainBatchesFallBackToOneFileAtATime() {
        assertNull(batch(folder -> ran(1, "f00000.go:1:1: x"), 2), "unexpected exit code");
        assertNull(batch(folder -> ran(2, "f00000.go:1:1: x\n" + BatchFiles.TRUNCATED), 2), "truncated diagnostics");
        assertNull(batch(folder -> ran(2, "panic: something else"), 2), "failure not attributable to a file");
        assertNull(batch(folder -> { throw new IllegalStateException("boom"); }, 2), "tool threw");
    }

    @Test
    void validateAllChunksAndFallsBack() {
        AtomicInteger singles = new AtomicInteger();
        AtomicInteger batches = new AtomicInteger();
        List<String> sources = new ArrayList<>();
        for (int i = 0; i < BatchFiles.BATCH_SIZE + 1; i++) {
            sources.add("s" + i);
        }
        List<ValidationResult> r = BatchFiles.validateAll(sources, ".go", folder -> {
            batches.incrementAndGet();
            return ran(0, "");
        }, ERR, c -> c == 0, "gofmt", s -> {
            singles.incrementAndGet();
            return ValidationResult.fail(3, "single");
        });
        assertEquals(sources.size(), r.size());
        assertEquals(1, batches.get(), "the first 200 files use one process");
        assertEquals(1, singles.get(), "a chunk of one file is checked directly");
        assertFalse(r.get(BatchFiles.BATCH_SIZE).valid());

        List<ValidationResult> fallback = BatchFiles.validateAll(List.of("a", "b"), ".go", folder -> ran(1, ""), ERR,
                c -> c == 0, "gofmt", s -> ValidationResult.ok());
        assertEquals(2, fallback.size());
        assertTrue(fallback.get(0).valid(), "an uncertain batch is re-checked one file at a time");
    }

    @Test
    void cleanupToleratesMissingAndNonEmptyFolders(@TempDir Path tmp) throws Exception {
        BatchFiles.deleteTree(null);
        BatchFiles.deleteTree(tmp.resolve("does-not-exist"));
        Path folder = Files.createDirectory(tmp.resolve("batch"));
        Files.writeString(Files.createDirectory(folder.resolve("nested")).resolve("keep.txt"), "x");
        BatchFiles.deleteTree(folder);
        assertTrue(Files.exists(folder.resolve("nested/keep.txt")), "a nested folder is left for JVM exit, not forced");
        assertNull(BatchFiles.parseInt("x"));
    }

    @Test
    void goAndPythonValidatorsBuildOneCommandPerBatch() {
        List<List<String>> commands = new ArrayList<>();
        CommandExecutor exec = (command, stdin) -> {
            commands.add(command);
            String folder = command.get(command.size() - 1);
            return command.get(0).equals("gofmt")
                    ? ran(2, folder + java.io.File.separator + "f00001.go:4:2: expected declaration")
                    : ran(0, "AIVERR f00000.py 12 invalid syntax\nSyntaxWarning: ignored");
        };
        List<ValidationResult> go = new GoSyntaxValidator(exec, "gofmt").validateAll(List.of("package a", "packag b"));
        assertTrue(go.get(0).valid());
        assertEquals(4, go.get(1).line());
        assertEquals(List.of("gofmt", "-l", "-e"), commands.get(0).subList(0, 3));

        List<ValidationResult> py = new PythonSyntaxValidator(exec, "python").validateAll(List.of("def f(:", "x = 1"));
        assertEquals(12, py.get(0).line());
        assertEquals("invalid syntax", py.get(0).detail());
        assertTrue(py.get(1).valid());
        assertEquals("-c", commands.get(1).get(1));
        assertEquals(2, commands.size(), "two files, one process each language");
    }

    @Test
    void gateUsesTheBatchResultForEachFile() {
        AtomicInteger singleCalls = new AtomicInteger();
        SourceValidator python = new SourceValidator() {
            @Override
            public ValidationResult validate(String source) {
                singleCalls.incrementAndGet();
                return ValidationResult.ok();
            }

            @Override
            public List<ValidationResult> validateAll(List<String> sources) {
                List<ValidationResult> out = new ArrayList<>();
                for (String s : sources) {
                    out.add(s.contains("broken") ? ValidationResult.fail(2, "invalid syntax") : ValidationResult.ok());
                }
                return out;
            }
        };
        SyntaxGate gate = new SyntaxGate(python);
        List<ChangedFile> files = List.of(file("a.py", "x = 1"), file("b.py", "broken"), file("empty.py", " "),
                file("c.go", "package c"), file("README.md", "text"));
        GateResult r = gate.evaluate(new AIVContext(Path.of("."), new Diff("b", "h", files, ""),
                new AIVConfig(List.of(), Map.of())));
        assertFalse(r.isPassed());
        assertEquals(1, r.getFindings().size());
        assertEquals("b.py", r.getFindings().get(0).getFilePath());
        assertEquals(0, singleCalls.get(), "python files went through validateAll");

        // The interface default checks one file at a time, so existing validators keep working unchanged.
        SourceValidator plain = s -> ValidationResult.fail(1, s);
        assertEquals(2, plain.validateAll(List.of("a", "b")).size());
    }

    private static ChangedFile file(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, content, null, "100644", "100644", null,
                "b".repeat(40), ChangedFile.ObjectType.BLOB, ChangedFile.SourceCompleteness.COMPLETE,
                ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
    }
}
