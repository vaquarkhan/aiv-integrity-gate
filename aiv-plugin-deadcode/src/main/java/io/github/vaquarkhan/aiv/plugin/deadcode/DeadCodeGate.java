/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.deadcode;

import io.github.vaquarkhan.aiv.model.AIVConfig;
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
 * Advisory gate for commented-out code left in a change. Default off.
 * Prose, TODOs, shebangs, URLs, and JavaDoc are ignored.
 *
 * @author Vaquar Khan
 */
public final class DeadCodeGate implements QualityGate {

    public static final String ID = "deadcode";
    public static final String RULE = "deadcode.commented-out-block";
    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)");
    private static final Pattern CODE = Pattern.compile(
            ".*([;{}=()]|\\b(return|if|for|while|class|def|import|package|public|private|var|let|const|function)\\b).*");

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        int minLines = minLines(context);
        Map<String, Set<Integer>> added = addedLines(context.getDiff().getRawDiff());
        boolean scoped = context.getDiff().getRawDiff() != null && !context.getDiff().getRawDiff().isBlank();
        List<Finding> findings = new ArrayList<>();
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            if (file.getChangeType() == ChangedFile.ChangeType.DELETED) {
                continue;
            }
            if (!scoped && file.getChangeType() != ChangedFile.ChangeType.ADDED) {
                continue;
            }
            String path = norm(file.getPath());
            Set<Integer> lines = added.getOrDefault(path, Set.of());
            findings.addAll(scan(path, file.getContent(), scoped, lines, minLines));
        }
        if (findings.isEmpty()) {
            return GateResult.pass(ID);
        }
        return GateResult.advisory(ID, findings.size() + " commented-out code block(s)", findings);
    }

    static List<Finding> scan(String path, String content, boolean scoped, Set<Integer> added, int minLines) {
        String[] lines = content.split("\n", -1);
        List<Finding> findings = new ArrayList<>();
        int runStart = -1;
        int runLen = 0;
        boolean inBlock = false;
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            boolean inScope = !scoped || added.contains(lineNo);
            Comment comment = classify(lines[i], inBlock);
            inBlock = comment.inBlock;
            if (inScope && comment.code) {
                if (runStart < 0) {
                    runStart = lineNo;
                }
                runLen++;
            } else {
                if (runLen >= minLines) {
                    findings.add(Finding.atLine(RULE, path, runStart,
                            "Commented-out code block (" + runLen + " lines) added at " + path + ":" + runStart));
                }
                runStart = -1;
                runLen = 0;
            }
        }
        if (runLen >= minLines) {
            findings.add(Finding.atLine(RULE, path, runStart,
                    "Commented-out code block (" + runLen + " lines) added at " + path + ":" + runStart));
        }
        return findings;
    }

    static Comment classify(String raw, boolean inBlock) {
        String trim = raw == null ? "" : raw.trim();
        boolean block = inBlock;
        String body = null;
        if (block) {
            body = trim.startsWith("*") ? trim.substring(1).trim() : trim;
            if (trim.contains("*/")) {
                block = false;
                int end = body.indexOf("*/");
                body = end >= 0 ? body.substring(0, end).trim() : body;
            }
        } else if (trim.startsWith("#!")) {
            return new Comment(false, false);
        } else if (trim.startsWith("//")) {
            body = trim.substring(2).trim();
        } else if (trim.startsWith("#")) {
            body = trim.substring(1).trim();
        } else if (trim.startsWith("/*")) {
            body = trim.substring(2).trim();
            if (body.endsWith("*/")) {
                body = body.substring(0, body.length() - 2).trim();
            } else {
                block = true;
            }
        }
        if (body == null) {
            return new Comment(false, block);
        }
        return new Comment(isCode(body), block);
    }

    static boolean isCode(String body) {
        if (body.isBlank() || body.startsWith("...") || body.startsWith("@")) {
            return false;
        }
        String upper = body.toUpperCase(Locale.ROOT);
        if (upper.startsWith("TODO") || upper.startsWith("FIX" + "ME") || upper.startsWith("XX" + "X")) {
            return false;
        }
        if (body.startsWith("http://") || body.startsWith("https://")) {
            return false;
        }
        return CODE.matcher(body).matches();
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
            } else if (line.startsWith("-") && !line.startsWith("---")) {
                // deleted line does not advance the new-file cursor
            } else if (!line.startsWith("\\")) {
                lineNo++;
            }
        }
        return map;
    }

    private static int minLines(AIVContext context) {
        AIVConfig.GateConfig gate = context.getConfig().findGate(ID).orElse(null);
        Object raw = gate == null ? null : gate.getConfig().get("min_lines");
        if (raw == null) {
            return 3;
        }
        if (!(raw instanceof Number number) || number.intValue() < 1) {
            throw new IllegalArgumentException("deadcode.min_lines must be an integer >= 1");
        }
        return number.intValue();
    }

    private static String norm(String path) {
        return path == null ? "" : path.replace('\\', '/');
    }

    record Comment(boolean code, boolean inBlock) {
    }
}
