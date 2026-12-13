/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.buildsmell;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Advisory build-file smells on added lines. Default off.
 *
 * @author Vaquar Khan
 */
public final class BuildSmellGate implements QualityGate {

    public static final String ID = "build-smell";
    public static final String PATH_RULE = "build-smell.hardcoded-path";
    public static final String IMAGE_RULE = "build-smell.unpinned-base-image";
    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)");
    private static final Pattern URL = Pattern.compile("https?://([^/\\s\"']+)");
    private static final Pattern ABS_PATH = Pattern.compile("(?i)([A-Z]:\\\\|/Users/|/home/|\\\\\\\\)");
    private static final Pattern FROM = Pattern.compile("(?i)^\\s*FROM\\s+(\\S+)");
    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "repo.maven.apache.org", "repo1.maven.org", "maven.apache.org",
            "www.w3.org", "schemas.xmlsoap.org", "www.apache.org");

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Map<String, Set<Integer>> added = addedLines(context.getDiff().getRawDiff());
        boolean scoped = context.getDiff().getRawDiff() != null && !context.getDiff().getRawDiff().isBlank();
        List<Finding> findings = new ArrayList<>();
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            if (file.getChangeType() == ChangedFile.ChangeType.DELETED) {
                continue;
            }
            String path = norm(file.getPath());
            if (!isBuildFile(path)) {
                continue;
            }
            if (!scoped && file.getChangeType() != ChangedFile.ChangeType.ADDED) {
                continue;
            }
            Set<Integer> lines = added.getOrDefault(path, Set.of());
            findings.addAll(scan(path, file.getContent(), scoped, lines));
        }
        if (findings.isEmpty()) {
            return GateResult.pass(ID);
        }
        return GateResult.advisory(ID, findings.size() + " build smell(s)", findings);
    }

    static List<Finding> scan(String path, String content, boolean scoped, Set<Integer> added) {
        String[] lines = content.split("\n", -1);
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            if (scoped && !added.contains(lineNo)) {
                continue;
            }
            String line = lines[i];
            Matcher from = FROM.matcher(line);
            if (from.find() && unpinned(from.group(1))) {
                findings.add(Finding.atLine(IMAGE_RULE, path, lineNo,
                        "Unpinned container base image on added line in " + path));
            }
            if (ABS_PATH.matcher(line).find() || disallowedUrl(line)) {
                findings.add(Finding.atLine(PATH_RULE, path, lineNo,
                        "Hardcoded path or remote URL on added line in " + path));
            }
        }
        return findings;
    }

    static boolean unpinned(String image) {
        String value = image;
        if (value.contains("@")) {
            return false;
        }
        int slash = value.lastIndexOf('/');
        String name = slash >= 0 ? value.substring(slash + 1) : value;
        int colon = name.lastIndexOf(':');
        if (colon < 0) {
            return true;
        }
        String tag = name.substring(colon + 1).toLowerCase(Locale.ROOT);
        return tag.isEmpty() || "latest".equals(tag);
    }

    static boolean disallowedUrl(String line) {
        Matcher matcher = URL.matcher(line);
        while (matcher.find()) {
            String host = matcher.group(1).toLowerCase(Locale.ROOT);
            if (!ALLOWED_HOSTS.contains(host)) {
                return true;
            }
        }
        return false;
    }

    static boolean isBuildFile(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        return name.equals("dockerfile")
                || name.startsWith("dockerfile.")
                || name.equals("pom.xml")
                || name.endsWith(".gradle")
                || name.equals("makefile")
                || lower.startsWith(".github/workflows/")
                || lower.endsWith(".gitlab-ci.yml");
    }

    static Map<String, Set<Integer>> addedLines(String rawDiff) {
        Map<String, Set<Integer>> map = new HashMap<>();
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
                    map.computeIfAbsent(current, key -> new HashSet<>());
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
            if (line.startsWith("+") && !line.startsWith("+++")) {
                map.get(current).add(lineNo);
                lineNo++;
            } else if (!(line.startsWith("-") && !line.startsWith("---")) && !line.startsWith("\\")) {
                lineNo++;
            }
        }
        return map;
    }

    private static String norm(String path) {
        return path == null ? "" : path.replace('\\', '/');
    }
}
