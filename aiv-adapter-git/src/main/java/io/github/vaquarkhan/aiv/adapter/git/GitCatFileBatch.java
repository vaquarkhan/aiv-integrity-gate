/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.git;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Reads many blobs from one {@code git cat-file --batch} process.
 * A missing object, a dead process, or a protocol error fails closed so the caller can fall back
 * to per-file {@code git show}.
 */
final class GitCatFileBatch {

    record Blob(byte[] bytes, boolean oversized) {
    }

    /** Ids per {@code git cat-file --batch} process. Package-private so tests can force a second call. */
    static int batchSize = 500;

    private GitCatFileBatch() {
    }

    static Map<String, Blob> read(Path workspace, String headRef, List<String> paths, long timeoutSeconds,
                                  long maxBytes) throws IOException {
        if (paths.isEmpty()) {
            return Map.of();
        }
        int size = batchSize < 1 ? 500 : batchSize;
        if (paths.size() > size) {
            Map<String, Blob> out = new LinkedHashMap<>();
            for (int from = 0; from < paths.size(); from += size) {
                int to = Math.min(from + size, paths.size());
                out.putAll(readOnce(workspace, headRef, paths.subList(from, to), timeoutSeconds, maxBytes));
            }
            return out;
        }
        return readOnce(workspace, headRef, paths, timeoutSeconds, maxBytes);
    }

    private static Map<String, Blob> readOnce(Path workspace, String headRef, List<String> paths, long timeoutSeconds,
                                              long maxBytes) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(gitCommand(), "cat-file", "--batch");
        pb.directory(workspace.toFile());
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        configureGitChild(pb);
        Process process = pb.start();
        java.util.concurrent.atomic.AtomicBoolean timedOut = new java.util.concurrent.atomic.AtomicBoolean();
        Thread watchdog = null;
        if (timeoutSeconds > 0) {
            watchdog = new Thread(() -> {
                try {
                    if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                        timedOut.set(true);
                        process.destroyForcibly();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "aiv-cat-file-timeout");
            watchdog.setDaemon(true);
            watchdog.start();
        }
        Map<String, Blob> out = new LinkedHashMap<>();
        try (InputStream in = process.getInputStream(); OutputStream stdin = process.getOutputStream()) {
            for (String path : paths) {
                stdin.write((headRef + ":" + path.replace('\\', '/') + "\n").getBytes(StandardCharsets.UTF_8));
                stdin.flush();
                out.put(path, readOne(in, path, maxBytes));
            }
        } catch (IOException e) {
            if (timedOut.get()) {
                throw new IOException("git cat-file --batch timed out", e);
            }
            throw e;
        } finally {
            process.destroyForcibly();
            if (watchdog != null) {
                watchdog.interrupt();
            }
        }
        return out;
    }

    static Blob readOne(InputStream in, String path, long maxBytes) throws IOException {
        String header = readLine(in);
        if (header == null) {
            throw new IOException("git cat-file --batch ended before " + path);
        }
        if (header.endsWith(" missing") || header.endsWith(" ambiguous")) {
            throw new IOException("Cannot read file from pinned head: " + path);
        }
        String[] parts = header.split(" ");
        if (parts.length != 3) {
            throw new IOException("Unexpected git cat-file header for " + path + ": " + header);
        }
        long size;
        try {
            size = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            throw new IOException("Unexpected git cat-file size for " + path + ": " + header);
        }
        if (size < 0) {
            throw new IOException("Negative git cat-file size for " + path);
        }
        if (size > maxBytes) {
            skipFully(in, size);
            expectNewline(in, path);
            return new Blob(new byte[0], true);
        }
        byte[] bytes = in.readNBytes((int) size);
        if (bytes.length != size) {
            throw new IOException("Short git cat-file payload for " + path);
        }
        expectNewline(in, path);
        return new Blob(bytes, false);
    }

    private static void expectNewline(InputStream in, String path) throws IOException {
        int nl = in.read();
        if (nl != '\n') {
            throw new IOException("Missing git cat-file terminator for " + path);
        }
    }

    private static void skipFully(InputStream in, long size) throws IOException {
        long left = size;
        byte[] buf = new byte[8192];
        while (left > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0) {
                throw new IOException("Short git cat-file skip");
            }
            left -= n;
        }
    }

    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        while (true) {
            int b = in.read();
            if (b < 0) {
                return buf.size() == 0 ? null : buf.toString(StandardCharsets.UTF_8);
            }
            if (b == '\n') {
                return buf.toString(StandardCharsets.UTF_8);
            }
            if (b != '\r') {
                buf.write(b);
            }
        }
    }

    private static String gitCommand() {
        String override = System.getProperty("aiv.git.executable");
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        return "git";
    }

    private static void configureGitChild(ProcessBuilder pb) {
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        pb.environment().put("GIT_PAGER", "cat");
    }
}
