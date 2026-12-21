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
 * Advisory build-file smells on added lines. Default off. {@code build-smell.ci-weakened} reports
 * added lines that hide failures or skip tests, test commands removed from a CI file, and deleted CI files.
 *
 * @author Vaquar Khan
 */
public final class BuildSmellGate implements QualityGate {

    public static final String ID = "build-smell";
    public static final String PATH_RULE = "build-smell.hardcoded-path";
    public static final String IMAGE_RULE = "build-smell.unpinned-base-image";
    public static final String CI_RULE = "build-smell.ci-weakened";
    private static final Pattern CI_MASK = Pattern.compile(
            "\\|\\|\\s*(true\\b|exit\\s+0\\b|:\\s*$)|\\bset\\s+\\+e\\b"
                    + "|\\bcontinue-on-error\\s*:\\s*true\\b|\\ballow_failure\\s*:\\s*true\\b");
    private static final Pattern TEST_SKIP = Pattern.compile(
            "-DskipTests\\b|-Dmaven\\.test\\.(skip|failure\\.ignore)=true\\b|-DskipITs\\b"
                    + "|<(skipTests|skipITs|maven\\.test\\.skip|testFailureIgnore)>\\s*true\\s*<"
                    + "|\\s-x\\s+test\\b|\\bpytest\\b.*\\s--co(llect-only)?\\b");
    private static final Pattern TEST_COMMAND = Pattern.compile(
            "\\b(mvnw?|gradlew?)\\b.*\\b(test|verify|check|build)\\b|\\bpytest\\b|\\btox\\b|\\bnox\\b"
                    + "|\\b(npm|yarn|pnpm)\\s+(run\\s+)?test\\b|\\bgo\\s+test\\b|\\bcargo\\s+test\\b");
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
        Map<String, Integer> removedTestCommands = removedTestCommands(context.getDiff().getRawDiff());
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            String path = norm(file.getPath());
            if (!isBuildFile(path)) {
                continue;
            }
            if (file.getChangeType() == ChangedFile.ChangeType.DELETED) {
                if (isCiFile(path)) {
                    findings.add(Finding.atLine(CI_RULE, path, 1,
                            "CI workflow deleted: " + path + ". Check that its checks still run elsewhere."));
                }
                continue;
            }
            int netRemoved = removedTestCommands.getOrDefault(path, 0);
            if (isCiFile(path) && netRemoved > 0) {
                findings.add(Finding.atLine(CI_RULE, path, 1, "Change removes " + netRemoved
                        + " test command line(s) from " + path + " without adding a replacement."));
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
            if ((isCiFile(path) && CI_MASK.matcher(line).find()) || TEST_SKIP.matcher(line).find()) {
                findings.add(Finding.atLine(CI_RULE, path, lineNo,
                        "Added line can hide failing tests or steps: '" + line.trim() + "'"));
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

    static boolean isCiFile(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.startsWith(".github/workflows/") || lower.endsWith(".gitlab-ci.yml");
    }

    /** Per path, test-command lines removed minus test-command lines added. Removed lines use the old path. */
    static Map<String, Integer> removedTestCommands(String rawDiff) {
        Map<String, Integer> net = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return net;
        }
        String[] lines = rawDiff.split("\n", -1);
        String oldPath = null;
        String newPath = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("--- ") && i + 1 < lines.length && lines[i + 1].startsWith("+++ ")) {
                oldPath = headerPath(line, "a/");
                newPath = headerPath(lines[++i], "b/");
            } else if (line.startsWith("-") && oldPath != null && TEST_COMMAND.matcher(line).find()) {
                net.merge(oldPath, 1, Integer::sum);
            } else if (line.startsWith("+") && newPath != null && TEST_COMMAND.matcher(line).find()) {
                net.merge(newPath, -1, Integer::sum);
            }
        }
        return net;
    }

    static String headerPath(String header, String prefix) {
        String rest = header.substring(4).trim();
        if ("/dev/null".equals(rest)) {
            return null;
        }
        return norm(rest.startsWith(prefix) ? rest.substring(prefix.length()) : rest);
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
