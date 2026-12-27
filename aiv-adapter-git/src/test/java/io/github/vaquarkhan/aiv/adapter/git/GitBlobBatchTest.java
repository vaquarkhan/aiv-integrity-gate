/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.git;

import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitBlobBatchTest {

    @AfterEach
    void restoreBatchSize() {
        GitCatFileBatch.batchSize = 500;
    }

    @Test
    void diffContentMatchesPerFileReadsIncludingBinary(@TempDir Path repo) throws Exception {
        init(repo);
        Files.writeString(repo.resolve("a.txt"), "one\n", StandardCharsets.UTF_8);
        Files.write(repo.resolve("bin.dat"), new byte[] {0, 1, 2, 3});
        run(repo, "add", "a.txt", "bin.dat");
        run(repo, "commit", "-m", "base");
        Files.writeString(repo.resolve("a.txt"), "two\n", StandardCharsets.UTF_8);
        run(repo, "add", "a.txt");
        run(repo, "commit", "-m", "head");
        Diff batched = new GitDiffProvider().getDiff(repo, "HEAD~1", "HEAD");
        String prev = System.getProperty("aiv.git.batch.disable");
        try {
            System.setProperty("aiv.git.batch.disable", "true");
            Diff shown = new GitDiffProvider().getDiff(repo, "HEAD~1", "HEAD");
            assertEquals(content(shown, "a.txt"), content(batched, "a.txt"));
        } finally {
            if (prev == null) {
                System.clearProperty("aiv.git.batch.disable");
            } else {
                System.setProperty("aiv.git.batch.disable", prev);
            }
        }
        assertEquals("two\n", content(batched, "a.txt"));
    }

    @Test
    void missingObjectFailsClosed(@TempDir Path repo) throws Exception {
        init(repo);
        Files.writeString(repo.resolve("a.txt"), "one\n", StandardCharsets.UTF_8);
        run(repo, "add", "a.txt");
        run(repo, "commit", "-m", "base");
        assertThrows(Exception.class, () -> GitCatFileBatch.read(
                repo, "HEAD", List.of("missing.txt"), 30, 1024));
    }

    @Test
    void readsInChunksOfBatchSize(@TempDir Path repo) throws Exception {
        init(repo);
        Files.writeString(repo.resolve("a.txt"), "a\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("b.txt"), "b\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("c.txt"), "c\n", StandardCharsets.UTF_8);
        run(repo, "add", "a.txt", "b.txt", "c.txt");
        run(repo, "commit", "-m", "base");
        GitCatFileBatch.batchSize = 2;
        Map<String, GitCatFileBatch.Blob> blobs = GitCatFileBatch.read(
                repo, "HEAD", List.of("a.txt", "b.txt", "c.txt"), 30, 1024);
        assertEquals("a\n", new String(blobs.get("a.txt").bytes(), StandardCharsets.UTF_8));
        assertEquals("c\n", new String(blobs.get("c.txt").bytes(), StandardCharsets.UTF_8));
        GitCatFileBatch.batchSize = 0;
        assertEquals("b\n", new String(GitCatFileBatch.read(
                repo, "HEAD", List.of("b.txt"), 30, 1024).get("b.txt").bytes(), StandardCharsets.UTF_8));
    }

    @Test
    void emptyPathListIsEmpty(@TempDir Path repo) throws Exception {
        assertTrue(GitCatFileBatch.read(repo, "HEAD", List.of(), 30, 1024).isEmpty());
    }

    @Test
    void defaultBatchSizeIsFiveHundred() {
        assertEquals(500, GitCatFileBatch.batchSize);
    }

    private static String content(Diff diff, String path) {
        return diff.getChangedFiles().stream()
                .filter(f -> path.equals(f.getPath()))
                .map(ChangedFile::getContent)
                .findFirst()
                .orElse("");
    }

    private static void init(Path repo) throws Exception {
        run(repo, "init");
        run(repo, "config", "user.email", "test@example.com");
        run(repo, "config", "user.name", "Test User");
    }

    private static void run(Path repo, String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = "git";
        System.arraycopy(args, 0, command, 1, args.length);
        Process p = new ProcessBuilder(command).directory(repo.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
    }
}
