/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a caller-supplied coverage artifact (JaCoCo XML or LCOV). A missing or unreadable
 * report yields no index. This is coverage evidence, not a mutation check.
 */
final class CoverageIndex {

    private static final Pattern SOURCEFILE = Pattern.compile(
            "<sourcefile\\b([^>]*)>(.*?)</sourcefile>", Pattern.DOTALL);
    private static final Pattern PACKAGE = Pattern.compile("<package\\b([^>]*)>");
    private static final Pattern LINE = Pattern.compile("<line\\b([^>]*)/?>");
    private static final Pattern ATTR = Pattern.compile("(\\w+)=\"([^\"]*)\"");

    private final Map<String, Map<Integer, Integer>> hits;

    private CoverageIndex(Map<String, Map<Integer, Integer>> hits) {
        this.hits = hits;
    }

    @FunctionalInterface
    interface Reader {
        String read(Path file) throws IOException;
    }

    static Reader READER = file -> Files.readString(file, StandardCharsets.UTF_8);

    static CoverageIndex load(Path workspace, Object configured) {
        if (workspace == null || !(configured instanceof String raw) || raw.isBlank()) {
            return null;
        }
        Path file = workspace.resolve(raw.trim()).normalize();
        if (!file.startsWith(workspace.normalize()) || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            String text = READER.read(file);
            String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
            if (name.endsWith(".xml") || text.contains("<report")) {
                return parseJacoco(text);
            }
            if (name.endsWith(".info") || name.endsWith(".lcov") || text.contains("\nDA:") || text.startsWith("SF:")) {
                return parseLcov(text);
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }

    Integer hits(String path, int line) {
        String norm = path == null ? "" : path.replace('\\', '/');
        Map<Integer, Integer> direct = hits.get(norm);
        if (direct != null && direct.containsKey(line)) {
            return direct.get(line);
        }
        for (Map.Entry<String, Map<Integer, Integer>> e : hits.entrySet()) {
            if (norm.endsWith(e.getKey()) || e.getKey().endsWith(norm)) {
                if (e.getValue().containsKey(line)) {
                    return e.getValue().get(line);
                }
            }
        }
        return null;
    }

    static CoverageIndex parseJacoco(String xml) {
        Map<String, Map<Integer, Integer>> hits = new HashMap<>();
        String packagePath = "";
        int cursor = 0;
        while (cursor < xml.length()) {
            Matcher pkg = PACKAGE.matcher(xml);
            Matcher src = SOURCEFILE.matcher(xml);
            boolean hasPkg = pkg.find(cursor);
            boolean hasSrc = src.find(cursor);
            if (!hasSrc) {
                break;
            }
            if (hasPkg && pkg.start() < src.start()) {
                packagePath = attr(pkg.group(1), "name");
                cursor = pkg.end();
                continue;
            }
            String file = attr(src.group(1), "name");
            String key = packagePath.isBlank() ? file : packagePath + "/" + file;
            Map<Integer, Integer> lines = hits.computeIfAbsent(key.replace('\\', '/'), k -> new HashMap<>());
            Matcher line = LINE.matcher(src.group(2));
            while (line.find()) {
                String nr = attr(line.group(1), "nr");
                String ci = attr(line.group(1), "ci");
                if (!nr.isEmpty() && !ci.isEmpty()) {
                    lines.put(Integer.parseInt(nr), Integer.parseInt(ci));
                }
            }
            cursor = src.end();
        }
        return new CoverageIndex(hits);
    }

    static CoverageIndex parseLcov(String text) {
        Map<String, Map<Integer, Integer>> hits = new HashMap<>();
        String current = null;
        for (String line : text.split("\n", -1)) {
            if (line.startsWith("SF:")) {
                current = line.substring(3).trim().replace('\\', '/');
                hits.computeIfAbsent(current, k -> new HashMap<>());
            } else if (current != null && line.startsWith("DA:")) {
                String rest = line.substring(3).trim();
                int comma = rest.indexOf(',');
                if (comma > 0) {
                    try {
                        int nr = Integer.parseInt(rest.substring(0, comma).trim());
                        int count = Integer.parseInt(rest.substring(comma + 1).trim().split(",", 2)[0]);
                        hits.get(current).put(nr, count);
                    } catch (NumberFormatException ignored) {
                        // Skip a malformed DA row; do not invent coverage.
                    }
                }
            } else if (line.startsWith("end_of_record")) {
                current = null;
            }
        }
        return new CoverageIndex(hits);
    }

    private static String attr(String raw, String name) {
        Matcher m = ATTR.matcher(raw == null ? "" : raw);
        while (m.find()) {
            if (name.equals(m.group(1))) {
                return m.group(2);
            }
        }
        return "";
    }
}
