/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.pkgexist;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** {@link ImportChecks.Repo} over the git checkout in the workspace. Read-only: ls-files, grep, file reads. */
final class GitRepo implements ImportChecks.Repo {

    static final long MAX_CONFIG_BYTES = 512 * 1024;

    private final Path workspace;
    private final String baseRef;
    Path discoveryCeiling;

    GitRepo(Path workspace, String baseRef) {
        this.workspace = workspace;
        this.baseRef = baseRef;
    }

    @Override
    public List<String> files() {
        Result r = git(List.of("ls-files", "-z"));
        if (r == null || r.exit() != 0) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String path : r.stdout().split("\0")) {
            if (!path.isEmpty()) {
                out.add(path);
            }
        }
        return out;
    }

    @Override
    public boolean usedAtBase(String regex) {
        // Exit 0: a match exists. Exit 1: no match. Anything else is unknown.
        if (baseRef != null && !baseRef.isBlank() && !baseRef.startsWith("-")) {
            Result atBase = git(List.of("grep", "-q", "-I", "-E", "-e", regex, baseRef));
            if (atBase != null && atBase.exit() <= 1) {
                return atBase.exit() == 0;
            }
        }
        // No usable base ref: a proposed change given as JSON (aiv verify, --diff-json) is not committed, so
        // the checkout's HEAD is the state before the change. Still unknown after that counts as "used".
        Result atHead = git(List.of("grep", "-q", "-I", "-E", "-e", regex, "HEAD"));
        return atHead == null || atHead.exit() != 1;
    }

    @Override
    public String read(String path) {
        try {
            Path root = workspace.toAbsolutePath().normalize();
            Path file = root.resolve(path).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file) || Files.size(file) > MAX_CONFIG_BYTES) {
                return null;
            }
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (Exception unreadable) {
            return null;
        }
    }

    record Result(int exit, String stdout) {
    }

    private Result git(List<String> args) {
        if (workspace == null) {
            return null;
        }
        try {
            List<String> command = new ArrayList<>(List.of("git", "-c", "core.quotepath=off"));
            command.addAll(args);
            ProcessBuilder builder = new ProcessBuilder(command).directory(workspace.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            if (discoveryCeiling != null) {
                builder.environment().put("GIT_CEILING_DIRECTORIES", discoveryCeiling.toRealPath().toString());
            }
            Process p = builder.start();
            p.getOutputStream().close();
            // git closes stdout when it is done, so reading to the end is the wait; the run budget bounds a hang.
            byte[] out = p.getInputStream().readAllBytes();
            return new Result(p.waitFor(), new String(out, StandardCharsets.UTF_8));
        } catch (Exception cannotRun) {
            return null;
        }
    }
}
