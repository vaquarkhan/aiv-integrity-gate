/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.invariant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Extracts added (+) lines per path from a unified diff ({@link io.github.vaquarkhan.aiv.model.Diff#getRawDiff()}).
 */
final class AddedLineIndex {

    private final Map<String, Set<String>> addedByPath;

    private AddedLineIndex(Map<String, Set<String>> addedByPath) {
        this.addedByPath = addedByPath;
    }

    static AddedLineIndex fromRawDiff(String rawDiff) {
        Map<String, Set<String>> map = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return new AddedLineIndex(map);
        }
        String current = null;
        for (String line : rawDiff.split("\n", -1)) {
            if (line.startsWith("+++ ")) {
                String rest = line.substring(4).trim();
                if (rest.startsWith("b/")) {
                    rest = rest.substring(2);
                }
                if ("/dev/null".equals(rest)) {
                    current = null;
                } else {
                    current = rest.replace('\\', '/');
                    map.computeIfAbsent(current, k -> new HashSet<>());
                }
                continue;
            }
            if (current == null) {
                continue;
            }
            if (line.startsWith("+") && !line.startsWith("+++")) {
                map.get(current).add(line.substring(1));
            }
        }
        return new AddedLineIndex(map);
    }

    boolean hasData() {
        return !addedByPath.isEmpty();
    }

    /**
     * True when any line of {@code content} that matches {@code needle} (case-insensitive substring)
     * also appears as an added line for {@code path}, or when there is no diff index (fall back: whole file).
     */
    boolean markerOnAddedLine(String path, String content, java.util.regex.Pattern needle) {
        if (content == null || content.isBlank()) {
            return false;
        }
        if (!hasData()) {
            return needle.matcher(content).find();
        }
        String norm = path == null ? "" : path.replace('\\', '/');
        Set<String> added = addedByPath.get(norm);
        if (added == null) {
            // File in changed set but not in rawDiff — treat full content (e.g. ADDED without patch).
            return needle.matcher(content).find();
        }
        // In rawDiff with no added lines (deletion-only change): nothing new can carry a marker.
        for (String addedLine : added) {
            if (needle.matcher(addedLine).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Like {@link #markerOnAddedLine} but matches {@code needle} against {@code masked}, a same-length copy
     * of {@code content} (see {@link CodeMasker}). A line counts when the original line was added and its
     * masked form matches.
     */
    boolean maskedMarkerOnAddedLine(String path, String content, String masked, java.util.regex.Pattern needle) {
        Set<String> added = addedByPath.get(path == null ? "" : path.replace('\\', '/'));
        if (!hasData() || added == null) {
            return needle.matcher(masked).find();
        }
        String[] lines = content.split("\n", -1);
        String[] maskedLines = masked.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (added.contains(lines[i]) && needle.matcher(maskedLines[i]).find()) {
                return true;
            }
        }
        return false;
    }

    List<String> paths() {
        return new ArrayList<>(addedByPath.keySet());
    }
}
