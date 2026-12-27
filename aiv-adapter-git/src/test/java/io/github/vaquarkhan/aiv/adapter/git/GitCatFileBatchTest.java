/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.git;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitCatFileBatchTest {

    @Test
    void readsBlobAndRejectsProtocolErrors() throws Exception {
        byte[] payload = "hello\n".getBytes(StandardCharsets.UTF_8);
        byte[] ok = concat("abc blob 6\n".getBytes(StandardCharsets.US_ASCII), payload, new byte[]{'\n'});
        GitCatFileBatch.Blob blob = GitCatFileBatch.readOne(new ByteArrayInputStream(ok), "a.txt", 100);
        assertArrayEquals(payload, blob.bytes());

        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream(new byte[0]), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("HEAD:a.txt missing\n".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("HEAD:a.txt ambiguous\n".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("not-a-header\n".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("abc blob xx\n".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("abc blob -1\n".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("abc blob 4\nab".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("abc blob 2\nabX".getBytes(StandardCharsets.US_ASCII)), "a.txt", 100));
    }

    @Test
    void oversizedBlobIsSkippedWithoutKeepingBytes() throws Exception {
        byte[] body = concat("abc blob 5\n".getBytes(StandardCharsets.US_ASCII),
                "12345".getBytes(StandardCharsets.US_ASCII), new byte[]{'\n'});
        GitCatFileBatch.Blob blob = GitCatFileBatch.readOne(new ByteArrayInputStream(body), "big.txt", 4);
        assertTrue(blob.oversized());
        assertEquals(0, blob.bytes().length);

        assertThrows(IOException.class, () -> GitCatFileBatch.readOne(
                new ByteArrayInputStream("abc blob 5\n12".getBytes(StandardCharsets.US_ASCII)), "big.txt", 4));
    }

    @Test
    void readLineHandlesCrAndTruncatedEof() throws Exception {
        assertEquals("ab", GitCatFileBatch.readLine(new ByteArrayInputStream("ab\r\n".getBytes(StandardCharsets.US_ASCII))));
        assertEquals("tail", GitCatFileBatch.readLine(new ByteArrayInputStream("tail".getBytes(StandardCharsets.US_ASCII))));
        assertEquals(null, GitCatFileBatch.readLine(new ByteArrayInputStream(new byte[0])));
    }

    @Test
    void batchReadsCommittedFiles(@TempDir Path repo) throws Exception {
        run(repo, "init");
        run(repo, "config", "user.email", "test@example.com");
        run(repo, "config", "user.name", "Test User");
        Files.writeString(repo.resolve("a.txt"), "alpha\n", StandardCharsets.UTF_8);
        run(repo, "add", "a.txt");
        run(repo, "commit", "-m", "add");
        Map<String, GitCatFileBatch.Blob> blobs = GitCatFileBatch.read(
                repo, "HEAD", List.of("a.txt"), 30, 1024);
        assertEquals("alpha\n", new String(blobs.get("a.txt").bytes(), StandardCharsets.UTF_8));
        assertTrue(GitCatFileBatch.read(repo, "HEAD", List.of(), 30, 1024).isEmpty());
        assertEquals("alpha\n", new String(GitCatFileBatch.read(
                repo, "HEAD", List.of("a.txt"), 0, 1024).get("a.txt").bytes(), StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> GitCatFileBatch.read(
                repo.resolve("missing-dir"), "HEAD", List.of("a.txt"), 1, 1024));

        boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path hung = repo.resolve(win ? "hung-git.cmd" : "hung-git.sh");
        if (win) {
            Files.writeString(hung, "@echo off\r\n:loop\r\ngoto loop\r\n");
        } else {
            Files.writeString(hung, "#!/bin/sh\nwhile true; do :; done\n");
            hung.toFile().setExecutable(true, true);
        }
        String prev = System.getProperty("aiv.git.executable");
        try {
            System.setProperty("aiv.git.executable", hung.toAbsolutePath().toString());
            IOException timeout = assertThrows(IOException.class, () -> GitCatFileBatch.read(
                    repo, "HEAD", List.of("a.txt"), 1, 1024));
            assertTrue(timeout.getMessage().contains("timed out"), timeout.getMessage());
        } finally {
            if (prev == null) {
                System.clearProperty("aiv.git.executable");
            } else {
                System.setProperty("aiv.git.executable", prev);
            }
        }
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            n += p.length;
        }
        byte[] out = new byte[n];
        int i = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, i, p.length);
            i += p.length;
        }
        return out;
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
