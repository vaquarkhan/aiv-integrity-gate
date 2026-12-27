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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreexistingParseFailureTest {

    private static final String OLD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static ChangedFile modified(String path, String content, String oldId) {
        return new ChangedFile(path, ChangedFile.ChangeType.MODIFIED, content,
                path, "100644", "100644", oldId, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                ChangedFile.ObjectType.BLOB, ChangedFile.SourceCompleteness.COMPLETE,
                ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
    }

    private static AIVContext ctx(Path workspace, ChangedFile file) {
        return new AIVContext(workspace, new Diff("base", "head", List.of(file), ""),
                new AIVConfig(List.of(), Map.of()));
    }

    private static SyntaxGate gate(SyntaxGate.BlobReader blobs) {
        return new SyntaxGate(src -> src.contains("print ") ? ValidationResult.fail(1, "python 2") : ValidationResult.ok(),
                src -> ValidationResult.ok(), src -> ValidationResult.ok(), src -> ValidationResult.ok(), blobs);
    }

    @Test
    void baseFailureBecomesUnverified(@TempDir Path dir) {
        SyntaxGate gate = gate((ws, id) -> "print 'old'\n");
        GateResult r = gate.evaluate(ctx(dir, modified("kafka-merge-pr.py", "print 'new'\n", OLD)));
        assertTrue(r.isPassed(), r.getMessage());
        assertEquals("syntax.unverified", r.getFindings().get(0).getRuleId());
        assertTrue(r.getMessage().contains("already did not parse before this change"));
    }

    @Test
    void addedValidBaseAndBadIdsStillBlock(@TempDir Path dir) {
        SyntaxGate preexisting = gate((ws, id) -> "print 'old'\n");
        ChangedFile added = new ChangedFile("new.py", ChangedFile.ChangeType.ADDED, "print 'x'\n",
                null, null, "100644", null, OLD, ChangedFile.ObjectType.BLOB,
                ChangedFile.SourceCompleteness.COMPLETE, ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
        assertFalse(preexisting.evaluate(ctx(dir, added)).isPassed());

        SyntaxGate validBase = gate((ws, id) -> "print('ok')\n");
        assertFalse(validBase.evaluate(ctx(dir, modified("a.py", "print 'x'\n", OLD))).isPassed());

        SyntaxGate missing = gate((ws, id) -> null);
        assertFalse(missing.evaluate(ctx(dir, modified("a.py", "print 'x'\n", OLD))).isPassed());

        SyntaxGate blank = gate((ws, id) -> "   ");
        assertFalse(blank.evaluate(ctx(dir, modified("a.py", "print 'x'\n", OLD))).isPassed());

        assertFalse(gate((ws, id) -> "print 'old'\n")
                .evaluate(ctx(dir, modified("a.py", "print 'x'\n", "not-an-id"))).isPassed());
        assertFalse(gate((ws, id) -> "print 'old'\n")
                .evaluate(ctx(dir, modified("a.py", "print 'x'\n", "0000000000000000000000000000000000000000")))
                .isPassed());
        assertFalse(gate((ws, id) -> "print 'old'\n")
                .evaluate(ctx(dir, new ChangedFile("a.py", ChangedFile.ChangeType.MODIFIED, "print 'x'\n")))
                .isPassed());

        ChangedFile renamed = new ChangedFile("b.py", ChangedFile.ChangeType.RENAMED, "print 'x'\n",
                "a.py", "100644", "100644", OLD, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                ChangedFile.ObjectType.BLOB, ChangedFile.SourceCompleteness.COMPLETE,
                ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
        GateResult renamedResult = gate((ws, id) -> "print 'old'\n").evaluate(ctx(dir, renamed));
        assertTrue(renamedResult.isPassed(), renamedResult.getMessage());

        SyntaxGate skippedBase = new SyntaxGate(
                src -> src.contains("print ") ? ValidationResult.fail(1, "python 2") : ValidationResult.skipped("no python"),
                src -> ValidationResult.ok(), src -> ValidationResult.ok(), src -> ValidationResult.ok(),
                (ws, id) -> "plain text\n");
        assertFalse(skippedBase.evaluate(ctx(dir, modified("a.py", "print 'x'\n", OLD))).isPassed());
    }

    @Test
    void realGitBlobIsRead(@TempDir Path dir) throws Exception {
        run(dir, "git", "init");
        run(dir, "git", "config", "user.email", "aiv@example.com");
        run(dir, "git", "config", "user.name", "AIV");
        Files.writeString(dir.resolve("old.py"), "print 'old'\n", StandardCharsets.UTF_8);
        run(dir, "git", "add", "old.py");
        run(dir, "git", "commit", "-m", "base");
        String oid = run(dir, "git", "rev-parse", "HEAD:old.py").trim();
        String blob = SyntaxGate.readGitBlob(dir, oid);
        assertTrue(blob.contains("print 'old'"));
        assertNull(SyntaxGate.readGitBlob(dir, "cccccccccccccccccccccccccccccccccccccccc"));
        assertNull(SyntaxGate.readGitBlob(null, oid));
        assertNull(SyntaxGate.readGitBlob(dir, null));
        assertNull(SyntaxGate.readGitBlob(dir.resolve("missing"), oid));
        SyntaxGate.blobReadTimeoutForTest = true;
        try {
            assertNull(SyntaxGate.readGitBlob(dir, oid));
        } finally {
            SyntaxGate.blobReadTimeoutForTest = false;
        }
        SyntaxGate.blobReadInterruptForTest = true;
        try {
            assertNull(SyntaxGate.readGitBlob(dir, oid));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            SyntaxGate.blobReadInterruptForTest = false;
            Thread.interrupted();
        }
        SyntaxGate gate = new SyntaxGate(
                src -> src.contains("print ") ? ValidationResult.fail(1, "python 2") : ValidationResult.ok());
        GateResult r = gate.evaluate(ctx(dir, modified("old.py", "print 'new'\n", oid)));
        assertTrue(r.isPassed(), r.getMessage());
        assertEquals("syntax.unverified", r.getFindings().get(0).getRuleId());
    }

    private static String run(Path dir, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
        return out;
    }
}
