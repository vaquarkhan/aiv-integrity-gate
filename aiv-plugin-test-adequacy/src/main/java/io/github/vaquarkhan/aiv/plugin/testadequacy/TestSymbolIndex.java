/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.testadequacy;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static names a changed test can mention: production file stems and declared types/functions.
 * Lexical evidence only; this is not a coverage or mutation check.
 */
final class TestSymbolIndex {

    private static final Set<String> GENERIC = Set.of(
            "util", "utils", "helper", "helpers", "common", "config", "constants", "types",
            "index", "main", "app", "api", "model", "models", "service", "impl");

    private static final Pattern DECLARED = Pattern.compile(
            "(?m)^\\s*(?:(?:public|protected|private|static|final|abstract|export|async|pub)\\s+)*"
                    + "(?:class|interface|enum|record|def|function|fun|fn|func)\\s+([A-Za-z_][A-Za-z0-9_]*)");

    private TestSymbolIndex() {
    }

    static Set<String> symbols(String path, String content) {
        Set<String> out = new LinkedHashSet<>();
        String stem = TestPaths.stem(TestPaths.basename(path));
        if (usable(stem)) {
            out.add(stem);
        }
        if (content != null) {
            Matcher m = DECLARED.matcher(content);
            while (m.find()) {
                if (usable(m.group(1))) {
                    out.add(m.group(1));
                }
            }
        }
        return out;
    }

    static boolean mentionsAny(String testContent, Set<String> symbols) {
        if (testContent == null || symbols.isEmpty()) {
            return false;
        }
        for (String symbol : symbols) {
            if (mentions(testContent, symbol)) {
                return true;
            }
        }
        return false;
    }

    static boolean mentions(String haystack, String symbol) {
        if (haystack == null || symbol == null || symbol.isEmpty()) {
            return false;
        }
        return Pattern.compile("\\b" + Pattern.quote(symbol) + "\\b", Pattern.CASE_INSENSITIVE)
                .matcher(haystack)
                .find();
    }

    private static boolean usable(String name) {
        return name != null && name.length() >= 3 && !GENERIC.contains(name.toLowerCase(Locale.ROOT));
    }
}
