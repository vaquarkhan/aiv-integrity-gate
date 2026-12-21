/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.design;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Added ({@code +}) lines per new-file path, with new-file line numbers, from a unified diff.
 */
final class AddedDiffLines {

    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@");

    record Line(int number, String text) {
    }

    static Map<String, List<Line>> parse(String rawDiff) {
        Map<String, List<Line>> map = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return map;
        }
        String current = null;
        int lineNo = 0;
        for (String line : rawDiff.split("\n", -1)) {
            if (line.startsWith("+++ ")) {
                String rest = line.substring(4).trim();
                if (rest.startsWith("b/")) {
                    rest = rest.substring(2);
                }
                current = "/dev/null".equals(rest) ? null : norm(rest);
                if (current != null) {
                    map.computeIfAbsent(current, key -> new ArrayList<>());
                }
                continue;
            }
            Matcher hunk = HUNK.matcher(line);
            if (hunk.find()) {
                lineNo = Integer.parseInt(hunk.group(1));
                continue;
            }
            if (current == null || lineNo < 1) {
                continue;
            }
            if (line.startsWith("+")) {
                map.get(current).add(new Line(lineNo, line.substring(1)));
                lineNo++;
            } else if (!line.startsWith("-") && !line.startsWith("\\")) {
                lineNo++;
            }
        }
        return map;
    }

    static String norm(String path) {
        return path == null ? "" : path.replace('\\', '/');
    }

    private AddedDiffLines() {
    }
}
