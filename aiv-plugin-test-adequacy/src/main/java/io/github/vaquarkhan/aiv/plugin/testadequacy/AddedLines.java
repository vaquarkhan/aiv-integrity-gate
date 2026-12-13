/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Index of added ({@code +}) line texts per path, parsed from a unified diff.
 * Used to scope checks to what the change introduced, never to pre-existing lines.
 */
final class AddedLines {

    private final Map<String, Set<String>> byPath;
    private final Map<String, Set<Integer>> lineNumbers;

    private AddedLines(Map<String, Set<String>> byPath, Map<String, Set<Integer>> lineNumbers) {
        this.byPath = byPath;
        this.lineNumbers = lineNumbers;
    }

    static AddedLines parse(String rawDiff) {
        Map<String, Set<String>> map = new HashMap<>();
        Map<String, Set<Integer>> numbers = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return new AddedLines(map, numbers);
        }
        String current = null;
        int nextNew = 0;
        for (String line : rawDiff.split("\n", -1)) {
            if (line.startsWith("+++ ")) {
                String rest = line.substring(4).trim();
                if (rest.startsWith("b/")) {
                    rest = rest.substring(2);
                }
                current = "/dev/null".equals(rest) ? null : rest.replace('\\', '/');
                if (current != null) {
                    map.computeIfAbsent(current, k -> new HashSet<>());
                    numbers.computeIfAbsent(current, k -> new HashSet<>());
                }
                nextNew = 0;
                continue;
            }
            if (current == null) {
                continue;
            }
            if (line.startsWith("@@")) {
                nextNew = hunkNewStart(line);
                continue;
            }
            if (line.startsWith("+") && !line.startsWith("+++")) {
                map.get(current).add(line.substring(1).trim());
                if (nextNew > 0) {
                    numbers.get(current).add(nextNew);
                    nextNew++;
                }
                continue;
            }
            if (nextNew > 0 && (line.startsWith(" ") || line.isEmpty())) {
                nextNew++;
            }
        }
        return new AddedLines(map, numbers);
    }

    private static int hunkNewStart(String header) {
        int plus = header.indexOf('+');
        if (plus < 0) {
            return 0;
        }
        int end = plus + 1;
        while (end < header.length() && Character.isDigit(header.charAt(end))) {
            end++;
        }
        if (end == plus + 1) {
            return 0;
        }
        return Integer.parseInt(header.substring(plus + 1, end));
    }

    boolean hasData() {
        return !byPath.isEmpty();
    }

    /**
     * True when {@code lineText} was added for {@code path}. When the diff carries no hunks at all
     * (in-memory diffs), every line of an ADDED file counts as added and MODIFIED files are not scoped.
     */
    boolean isAdded(String path, String lineText, boolean fileIsAdded) {
        if (!hasData()) {
            return fileIsAdded;
        }
        Set<String> lines = byPath.get(path == null ? "" : path.replace('\\', '/'));
        if (lines == null) {
            return fileIsAdded;
        }
        return lines.contains(lineText == null ? "" : lineText.trim());
    }

    Set<Integer> addedLineNumbers(String path) {
        Set<Integer> lines = lineNumbers.get(path == null ? "" : path.replace('\\', '/'));
        return lines == null ? Set.of() : Set.copyOf(lines);
    }
}
