/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.pkgexist;

import io.github.vaquarkhan.aiv.model.ChangedFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds imports of third-party packages that a change introduces for the first time, in Python, JavaScript /
 * TypeScript, Java and Go source. A manifest check alone misses a made-up package that is imported but never declared.
 *
 * <p>An import becomes a candidate only when every local explanation fails, in this order:
 * <ol>
 *   <li>it is on an added line (or in an added file), outside comments and docstrings;</li>
 *   <li>it is not relative, not a standard-library or runtime built-in module;</li>
 *   <li>no tracked file or folder carries that name (a local module or path alias);</li>
 *   <li>no manifest or build config in the repository mentions it (declared, or an alias);</li>
 *   <li>the same import does not already exist at the base commit (an established import is not new).</li>
 * </ol>
 * Steps 3 to 5 need a git checkout. Without one nothing is reported: novelty cannot be shown.
 *
 * <p>Python, JavaScript and Java candidates are then looked up in their public indexes by the gate. A Go
 * candidate needs no lookup: an import path outside every module in {@code go.mod} cannot build.
 */
final class ImportChecks {

    /** What the checks need from the repository; a seam so tests do not need git. */
    interface Repo {
        /** Tracked paths with forward slashes, or null when this is not a git checkout. */
        List<String> files();

        /** True when a tracked file at the base commit matches the POSIX extended regex. Unknown counts as true. */
        boolean usedAtBase(String regex);

        /** Content of a tracked file at the head, or null. */
        String read(String path);
    }

    record Candidate(String ecosystem, String name, String path, int line) {
    }

    /** Distinct new names examined per run; a change that introduces more is not looked at further. */
    static final int MAX_CANDIDATES = 50;
    static final int MAX_CONFIG_FILES = 400;

    private static final Set<String> PYTHON_STDLIB = resource("python-stdlib.txt");
    private static final Set<String> PYTHON_KNOWN_IMPORTS = resource("python-import-names.txt");
    private static final Set<String> NODE_BUILTINS = Set.of("assert", "async_hooks", "buffer", "child_process",
            "cluster", "console", "constants", "crypto", "dgram", "diagnostics_channel", "dns", "domain", "events",
            "fs", "http", "http2", "https", "inspector", "module", "net", "os", "path", "perf_hooks", "process",
            "punycode", "querystring", "readline", "repl", "stream", "string_decoder", "sys", "timers", "tls",
            "trace_events", "tty", "url", "util", "v8", "vm", "wasi", "worker_threads", "zlib", "test", "sqlite");

    private static final Pattern PY_IMPORT = Pattern.compile(
            "^\\s*(?:import\\s+([A-Za-z_][\\w.]*(?:\\s+as\\s+\\w+)?(?:\\s*,\\s*[A-Za-z_][\\w.]*(?:\\s+as\\s+\\w+)?)*)"
                    + "|from\\s+([A-Za-z_][\\w.]*)\\s+import\\b)");
    private static final Pattern JS_IMPORT = Pattern.compile(
            "^\\s*(?:import\\s+(?:[^'\"]*?\\sfrom\\s+)?|export\\s+[^'\"]*?\\sfrom\\s+|\\}\\s*from\\s+)['\"]([^'\"]+)['\"]"
                    + "|\\b(?:require|import)\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)");
    private static final Pattern NPM_NAME = Pattern.compile(
            "^(?:@[a-z0-9~-][a-z0-9._~-]*/)?[a-z0-9~-][a-z0-9._~-]*$");
    private static final Pattern JAVA_IMPORT = Pattern.compile(
            "^\\s*import\\s+(?!static\\b)([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+)\\s*;");
    private static final List<String> JAVA_BUILTIN_PREFIXES = List.of("java.", "javax.", "jakarta.", "com.sun.");
    private static final Pattern GO_SINGLE = Pattern.compile("^\\s*import\\s+(?:[\\w.]+\\s+)?\"([^\"]+)\"");
    private static final Pattern GO_IN_BLOCK = Pattern.compile("^\\s*(?:[\\w.]+\\s+)?\"([^\"]+)\"\\s*(?://.*)?$");
    private static final Pattern GO_MOD_PATH = Pattern.compile(
            "^\\s*(?:module\\s+|require\\s+|replace\\s+)?\"?([A-Za-z0-9][A-Za-z0-9._~-]*\\.[A-Za-z0-9._~/-]+)\"?(?:\\s|$)");
    private static final Pattern NOT_SOURCE = Pattern.compile(
            "(?i)(?:^|/)(?:node_modules|fixtures?|__fixtures__|testdata|test-data|test_data"
                    + "|__snapshots__|golden|testcases)/");
    private static final Pattern PY_MANIFEST = Pattern.compile(
            "(?i)(?:^|/)(?:requirements[^/]*\\.(?:txt|in)|pyproject\\.toml|setup\\.py|setup\\.cfg|pipfile"
                    + "|environment[^/]*\\.ya?ml|constraints[^/]*\\.txt|tox\\.ini)$");
    private static final Pattern JS_CONFIG = Pattern.compile(
            "(?i)(?:^|/)(?:package\\.json|[tj]sconfig[^/]*\\.json|deno\\.jsonc?|import_?map\\.json"
                    + "|(?:vite|vitest|webpack|rollup|next|babel|jest|metro|esbuild|rspack)\\.config\\.[cm]?[jt]s|\\.babelrc)$");

    private ImportChecks() {
    }

    /**
     * @param addedByPath trimmed added lines per path, from the unified diff
     * @param hasIndex    false when the diff carries no hunks; then only added files are read
     */
    static List<Candidate> find(List<ChangedFile> files, Map<String, Set<String>> addedByPath, boolean hasIndex,
                                Set<String> allow, Repo repo) {
        Map<String, Candidate> raw = new LinkedHashMap<>();
        Set<String> changedNames = new HashSet<>();
        for (ChangedFile f : files) {
            String path = PackageExistenceGate.norm(f.getPath());
            addNames(path, changedNames);
            String language = language(path);
            String content = f.getContent();
            if (language == null || content == null || NOT_SOURCE.matcher(path).find()) {
                continue;
            }
            boolean whole = f.getChangeType() == ChangedFile.ChangeType.ADDED;
            Set<String> added = addedByPath.getOrDefault(path, Set.of());
            if (!whole && (!hasIndex || added.isEmpty())) {
                continue;
            }
            for (Candidate c : extract(language, path, content, added, whole)) {
                if (!allow.contains(c.name().toLowerCase(Locale.ROOT))) {
                    raw.putIfAbsent(c.ecosystem() + ":" + c.name(), c);
                }
            }
        }
        if (raw.isEmpty()) {
            return List.of();
        }
        List<String> tracked = repo.files();
        if (tracked == null) {
            return List.of();
        }
        Set<String> localNames = new HashSet<>(changedNames);
        Set<String> localJavaClasses = new HashSet<>();
        for (ChangedFile file : files) {
            String javaClass = javaClass(PackageExistenceGate.norm(file.getPath()));
            if (javaClass != null) localJavaClasses.add(javaClass);
        }
        StringBuilder python = new StringBuilder();
        StringBuilder javascript = new StringBuilder();
        List<String> goModules = new ArrayList<>();
        int configs = 0;
        for (String path : tracked) {
            addNames(path, localNames);
            String javaClass = javaClass(path);
            if (javaClass != null) localJavaClasses.add(javaClass);
            boolean py = PY_MANIFEST.matcher(path).find();
            boolean js = JS_CONFIG.matcher(path).find();
            boolean go = path.equals("go.mod") || path.endsWith("/go.mod");
            if ((py || js || go) && configs < MAX_CONFIG_FILES) {
                configs++;
                String text = repo.read(path);
                if (text == null) {
                    continue;
                }
                if (py) {
                    python.append(text.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-")).append('\n');
                } else if (js) {
                    javascript.append(text).append('\n');
                } else {
                    goModules.addAll(goModulePaths(text));
                }
            }
        }
        List<Candidate> out = new ArrayList<>();
        int examined = 0;
        for (Candidate c : raw.values()) {
            if (examined == MAX_CANDIDATES) {
                break;
            }
            boolean local = switch (c.ecosystem()) {
                case "pypi" -> localNames.contains(c.name()) || mentions(python, HttpRegistryClient.normalizePypi(c.name()));
                case "npm" -> localNames.contains(firstSegment(c.name())) || jsMentions(javascript, c.name());
                case "maven-class" -> localJavaClasses.stream()
                        .anyMatch(clazz -> c.name().equals(clazz) || c.name().startsWith(clazz + "."));
                default -> goModules.isEmpty() || goModules.stream().anyMatch(m -> under(c.name(), m));
            };
            if (local) {
                continue;
            }
            examined++;
            if (!repo.usedAtBase(basePattern(c))) {
                out.add(c);
            }
        }
        return out;
    }

    static String language(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".java")) {
            return "java";
        }
        if (p.endsWith(".py")) {
            return "python";
        }
        if (p.endsWith(".go")) {
            return "go";
        }
        for (String ext : List.of(".js", ".mjs", ".cjs", ".jsx", ".ts", ".mts", ".cts", ".tsx")) {
            if (p.endsWith(ext)) {
                return "javascript";
            }
        }
        return null;
    }

    static List<Candidate> extract(String language, String path, String content, Set<String> added, boolean whole) {
        List<Candidate> out = new ArrayList<>();
        String[] lines = content.split("\n", -1);
        String[] codeLines = withoutComments(content).split("\n", -1);
        boolean inDocstring = false;
        boolean inGoImportBlock = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String codeLine = codeLines[i];
            String trimmed = codeLine.trim();
            boolean isNew = whole || added.contains(trimmed);
            switch (language) {
                case "java" -> {
                    if (isNew) {
                        Matcher m = JAVA_IMPORT.matcher(codeLine);
                        if (m.find() && JAVA_BUILTIN_PREFIXES.stream().noneMatch(m.group(1)::startsWith)) {
                            out.add(new Candidate("maven-class", m.group(1), path, i + 1));
                        }
                    }
                }
                case "python" -> {
                    boolean wasInside = inDocstring;
                    if ((count(line, "\"\"\"") + count(line, "'''")) % 2 == 1) {
                        inDocstring = !inDocstring;
                    }
                    if (isNew && !wasInside && !inDocstring) {
                        for (String name : pythonNames(line)) {
                            out.add(new Candidate("pypi", name, path, i + 1));
                        }
                    }
                }
                case "go" -> {
                    if (trimmed.startsWith("import (")) {
                        inGoImportBlock = true;
                    } else if (inGoImportBlock && trimmed.startsWith(")")) {
                        inGoImportBlock = false;
                    } else if (isNew) {
                        Matcher m = (inGoImportBlock ? GO_IN_BLOCK : GO_SINGLE).matcher(codeLine);
                        if (m.find() && firstSegment(m.group(1)).contains(".")) {
                            out.add(new Candidate("go", m.group(1), path, i + 1));
                        }
                    }
                }
                default -> {
                    if (isNew) {
                        Matcher m = JS_IMPORT.matcher(codeLine);
                        while (m.find()) {
                            String pkg = npmPackage(m.group(1) != null ? m.group(1) : m.group(2));
                            if (pkg != null) {
                                out.add(new Candidate("npm", pkg, path, i + 1));
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    /** Removes line and block comments while preserving strings, newlines and character positions. */
    static String withoutComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        boolean block = false;
        char quote = 0;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (block) {
                if (c == '*' && next == '/') {
                    out.append("  ");
                    i++;
                    block = false;
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
            } else if (quote != 0) {
                out.append(c);
                if (c == '\\' && i + 1 < source.length()) {
                    out.append(source.charAt(++i));
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                out.append(c);
            } else if (c == '/' && next == '*') {
                out.append("  ");
                i++;
                block = true;
            } else if (c == '/' && next == '/') {
                out.append("  ");
                i++;
                while (i + 1 < source.length() && source.charAt(i + 1) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Top-level third-party module names imported by one Python line. */
    static List<String> pythonNames(String line) {
        List<String> out = new ArrayList<>();
        Matcher m = PY_IMPORT.matcher(line);
        if (!m.find()) {
            return out;
        }
        String list = m.group(1) != null ? m.group(1) : m.group(2);
        for (String part : list.split(",")) {
            String top = part.trim().split("[\\s.]", 2)[0];
            if (!top.startsWith("_") && !PYTHON_STDLIB.contains(top) && !PYTHON_KNOWN_IMPORTS.contains(top)) {
                out.add(top);
            }
        }
        return out;
    }

    /** npm package name of an import specifier, or null when the specifier is not a registry package. */
    static String npmPackage(String specifier) {
        if (specifier.startsWith(".") || specifier.startsWith("/") || specifier.startsWith("#")
                || specifier.startsWith("~") || specifier.startsWith("@/") || specifier.matches(".*[:!?$*{}\\s].*")) {
            return null;
        }
        String[] parts = specifier.split("/");
        String name = specifier.startsWith("@") && parts.length > 1 ? parts[0] + "/" + parts[1] : parts[0];
        return NPM_NAME.matcher(name).matches() && !NODE_BUILTINS.contains(name) ? name : null;
    }

    static List<String> goModulePaths(String goMod) {
        List<String> out = new ArrayList<>();
        for (String line : goMod.split("\n")) {
            Matcher m = GO_MOD_PATH.matcher(line.replaceFirst("//.*$", ""));
            if (m.find()) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    static boolean under(String importPath, String module) {
        return importPath.equals(module) || importPath.startsWith(module + "/");
    }

    static String firstSegment(String name) {
        int slash = name.indexOf('/');
        return slash < 0 ? name : name.substring(0, slash);
    }

    /** Fully qualified class name inferred from a conventional Java source path, or null. */
    static String javaClass(String path) {
        if (path == null || !path.endsWith(".java")) return null;
        String normalized = path.replace('\\', '/');
        int marker = normalized.lastIndexOf("/java/");
        String relative = marker >= 0 ? normalized.substring(marker + 6)
                : normalized.startsWith("java/") ? normalized.substring(5) : null;
        if (relative == null || relative.equals("module-info.java") || relative.equals("package-info.java")) return null;
        String name = relative.substring(0, relative.length() - 5).replace('/', '.');
        return name.matches("[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+") ? name : null;
    }

    /** Folder names and file names up to the first dot: what a local module or path alias would be called. */
    static void addNames(String path, Set<String> names) {
        for (String segment : path.split("/")) {
            int dot = segment.indexOf('.', 1);
            names.add(dot < 0 ? segment : segment.substring(0, dot));
        }
    }

    /** {@code name} as a whole word of the normalized manifest text. */
    static boolean mentions(CharSequence normalizedText, String name) {
        return Pattern.compile("(?:^|[^a-z0-9-])" + Pattern.quote(name) + "(?:[^a-z0-9-]|$)", Pattern.MULTILINE)
                .matcher(normalizedText).find();
    }

    /** A package.json key, or a path alias in a build config: the name or its first segment in quotes. */
    static boolean jsMentions(CharSequence text, String pkg) {
        String all = text.toString();
        String first = firstSegment(pkg);
        for (String quote : List.of("\"", "'")) {
            if (all.contains(quote + pkg + quote) || all.contains(quote + pkg + "/") || all.contains(quote + first + quote)
                    || all.contains(quote + first + "/*")) {
                return true;
            }
        }
        return false;
    }

    /** POSIX extended regex that finds the same import in a tracked file at the base commit. */
    static String basePattern(Candidate c) {
        String name = c.name().replaceAll("([.\\[\\]()*+?{}|^$\\\\])", "\\\\$1");
        return switch (c.ecosystem()) {
            case "pypi" -> "^[[:space:]]*(import|from)[[:space:]]+(.*,[[:space:]]*)?" + name + "([[:space:].,]|$)";
            // The name as a whole token anywhere (source, manifest, lock file). No quote characters in the
            // pattern: it is passed to git as a process argument, and quotes are not portable there.
            case "npm" -> "(^|[^[:alnum:]_@/.-])" + name + "([^[:alnum:]_.-]|$)";
            case "maven-class" -> "^[[:space:]]*import[[:space:]]+" + name + "[[:space:]]*;";
            default -> "(^|[^[:alnum:]_/.-])" + name + "([^[:alnum:]_/.-]|$)";
        };
    }

    private static int count(String line, String token) {
        int n = 0;
        for (int at = line.indexOf(token); at >= 0; at = line.indexOf(token, at + token.length())) {
            n++;
        }
        return n;
    }

    static Set<String> resource(String name) {
        Set<String> out = new HashSet<>();
        try (InputStream in = ImportChecks.class.getResourceAsStream(name);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    out.add(line.trim());
                }
            }
        } catch (IOException | NullPointerException missing) {
            throw new UncheckedIOException("missing bundled list " + name, new IOException(String.valueOf(missing)));
        }
        return Set.copyOf(out);
    }
}
