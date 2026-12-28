/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.invariant;

import java.util.Locale;

/**
 * Blanks the contents of string literals and comments so a pattern only sees executable code.
 *
 * <p>The result has the same length as the input and keeps every line break at the same offset, so
 * line {@code i} of the masked text corresponds to line {@code i} of the original. Quote characters
 * stay in place; only what is between them becomes spaces.
 *
 * <p>Python files use {@code #} comments and {@code '''}/{@code """} strings. Every other file uses
 * {@code //} line comments, slash-star block comments, {@code """} strings (Scala, Kotlin, Java text blocks)
 * and backtick strings (JavaScript templates, Go raw strings). Single- and double-quoted strings end at
 * the closing quote or at the end of the line, so an unbalanced quote (a Scala symbol, a Rust lifetime)
 * cannot blank the rest of the file. A backslash escapes the next character, also inside triple-quoted
 * strings ({@code \"""} in a Java text block or Python string), except in Scala and Kotlin, whose
 * triple-quoted strings are raw.
 */
final class CodeMasker {

    private CodeMasker() {
    }

    /**
     * Blanks only string literals, while preserving comments. Placeholder and edit-artifact rules look for
     * comment text, but a test fixture such as {@code "// FIXME"} must not become a finding.
     */
    static String maskStrings(String path, String content) {
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        boolean python = lower.endsWith(".py");
        boolean rawTriple = lower.endsWith(".scala") || lower.endsWith(".sc")
                || lower.endsWith(".kt") || lower.endsWith(".kts");
        int n = content.length();
        StringBuilder out = new StringBuilder(n);
        int i = 0;
        while (i < n) {
            char c = content.charAt(i);
            if (python ? c == '#' : content.startsWith("//", i)) {
                int newline = content.indexOf('\n', i);
                int end = newline < 0 ? n : newline;
                out.append(content, i, end);
                i = end;
            } else if (!python && content.startsWith("/*", i)) {
                int close = content.indexOf("*/", i + 2);
                int end = close < 0 ? n : close + 2;
                out.append(content, i, end);
                i = end;
            } else if (c == '"' || c == '\'' || c == '`' && !python) {
                i = string(out, content, i, c, python, rawTriple);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    static String mask(String path, String content) {
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        boolean python = lower.endsWith(".py");
        boolean rawTriple = lower.endsWith(".scala") || lower.endsWith(".sc")
                || lower.endsWith(".kt") || lower.endsWith(".kts");
        int n = content.length();
        StringBuilder out = new StringBuilder(n);
        int i = 0;
        while (i < n) {
            char c = content.charAt(i);
            if (python ? c == '#' : content.startsWith("//", i)) {
                int newline = content.indexOf('\n', i);
                int end = newline < 0 ? n : newline;
                blank(out, content, i, end);
                i = end;
            } else if (!python && content.startsWith("/*", i)) {
                int close = content.indexOf("*/", i + 2);
                int end = close < 0 ? n : close + 2;
                blank(out, content, i, end);
                i = end;
            } else if (c == '"' || c == '\'' || c == '`' && !python) {
                i = string(out, content, i, c, python, rawTriple);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int string(StringBuilder out, String content, int start, char quote, boolean python,
                              boolean rawTriple) {
        int n = content.length();
        String triple = String.valueOf(quote).repeat(3);
        if ((quote == '"' || python) && content.startsWith(triple, start)) {
            out.append(triple);
            int j = start + 3;
            while (j < n && !content.startsWith(triple, j)) {
                int step = !rawTriple && content.charAt(j) == '\\' && j + 1 < n ? 2 : 1;
                blank(out, content, j, j + step);
                j += step;
            }
            if (j >= n) {
                return n;
            }
            out.append(triple);
            return j + 3;
        }
        boolean multiline = quote == '`';
        out.append(quote);
        int j = start + 1;
        while (j < n) {
            char d = content.charAt(j);
            if (d == quote) {
                out.append(quote);
                return j + 1;
            }
            if (d == '\n' && !multiline) {
                return j;
            }
            if (d == '\\' && j + 1 < n && content.charAt(j + 1) != '\n') {
                out.append("  ");
                j += 2;
                continue;
            }
            out.append(d == '\n' ? '\n' : ' ');
            j++;
        }
        return n;
    }

    private static void blank(StringBuilder out, String content, int from, int to) {
        for (int k = from; k < to; k++) {
            char ch = content.charAt(k);
            out.append(ch == '\n' || ch == '\r' ? ch : ' ');
        }
    }
}
