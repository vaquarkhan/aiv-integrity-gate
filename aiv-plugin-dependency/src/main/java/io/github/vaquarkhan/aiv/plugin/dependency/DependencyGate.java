/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.dependency;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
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
 * Validates that imports are covered by declared dependencies and known package roots.
 *
 * @author Vaquar Khan
 */
public final class DependencyGate implements QualityGate {

    private static final JavaParser JAVA_PARSER = new JavaParser(
            new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));

    private static final Logger log = LoggerFactory.getLogger(DependencyGate.class);
    private static final Set<String> JAVA_BUILTIN_PREFIXES = Set.of("java.", "javax.", "jakarta.", "com.sun.");
    /** An import statement, not prose such as "import the file" in a docstring. */
    private static final Pattern PY_IMPORT = Pattern.compile(
            "^\\s*(?:import\\s+([A-Za-z_][\\w.]*)\\s*(?:as\\s+\\w+\\s*)?(?:[,#;\\\\(]|$)"
                    + "|from\\s+(\\.*[A-Za-z_][\\w.]*|\\.+)\\s+import\\b)");
    private static final Pattern PY_TEST_FILE = Pattern.compile(
            "(?:^|/)(?:tests?/|test_[^/]*\\.py$|[^/]*_test\\.py$|conftest\\.py$)");
    private static final Pattern GROUP_ID_TAG = Pattern.compile("<groupId>\\s*([^<]+?)\\s*</groupId>");
    private static final Pattern PY_REQUIREMENT = Pattern.compile(
            "[\"']([A-Za-z0-9][A-Za-z0-9._-]*)\\s*(?:\\[[^\\]\"']*\\])?\\s*(?:[<>=!~;@][^\"']*)?[\"']");
    private static final List<String> PY_LOCKFILES = List.of("uv.lock", "poetry.lock", "pdm.lock");
    private static final Pattern CONDA_DEP = Pattern.compile(
            "^\\s*-\\s+['\"]?([A-Za-z0-9][A-Za-z0-9._-]*)");
    private static final Pattern LOCK_PACKAGE = Pattern.compile("(?m)^name = \"([^\"]+)\"");
    private static final Pattern TRIPLE_QUOTE = Pattern.compile("\"\"\"|'''");
    private static final Pattern TOML_KEY_VALUE = Pattern.compile("^([A-Za-z0-9_.\"-]+)\\s*=\\s*(.*)$");

    /**
     * Top-level modules shipped with CPython's standard library. Imports of these are never
     * declared in a requirements manifest, so flagging them produces false positives. Kept as a
     * static allowlist (Python has no {@code java.*}-style prefix convention for stdlib).
     */
    private static final Set<String> PYTHON_STDLIB = Set.of(
            "abc", "aifc", "argparse", "array", "ast", "asynchat", "asyncio", "asyncore", "atexit",
            "base64", "bdb", "binascii", "bisect", "builtins", "bz2", "calendar", "cgi", "cgitb",
            "chunk", "cmath", "cmd", "code", "codecs", "codeop", "collections", "colorsys",
            "compileall", "concurrent", "configparser", "contextlib", "contextvars", "copy",
            "copyreg", "cProfile", "crypt", "csv", "ctypes", "curses", "dataclasses", "datetime",
            "dbm", "decimal", "difflib", "dis", "doctest", "email", "encodings", "ensurepip", "enum",
            "errno", "faulthandler", "fcntl", "filecmp", "fileinput", "fnmatch", "fractions", "ftplib",
            "functools", "gc", "getopt", "getpass", "gettext", "glob", "graphlib", "grp", "gzip",
            "hashlib", "heapq", "hmac", "html", "http", "imaplib", "imp", "importlib", "inspect", "io",
            "ipaddress", "itertools", "json", "keyword", "linecache", "locale", "logging", "lzma",
            "mailbox", "marshal", "math", "mimetypes", "mmap", "multiprocessing", "netrc", "numbers",
            "operator", "optparse", "os", "pathlib", "pdb", "pickle", "pickletools", "pkgutil",
            "platform", "plistlib", "poplib", "posix", "pprint", "profile", "pstats", "pty", "pwd",
            "py_compile", "pyclbr", "pydoc", "queue", "quopri", "random", "re", "readline", "reprlib",
            "resource", "rlcompleter", "runpy", "sched", "secrets", "select", "selectors", "shelve",
            "shlex", "shutil", "signal", "site", "smtplib", "sndhdr", "socket", "socketserver",
            "sqlite3", "ssl", "stat", "statistics", "string", "stringprep", "struct", "subprocess",
            "sunau", "symtable", "sys", "sysconfig", "syslog", "tabnanny", "tarfile", "telnetlib",
            "tempfile", "termios", "textwrap", "threading", "time", "timeit", "tkinter", "token",
            "tokenize", "tomllib", "trace", "traceback", "tracemalloc", "tty", "turtle", "types",
            "typing", "unicodedata", "unittest", "urllib", "uuid", "venv", "warnings", "wave",
            "weakref", "webbrowser", "wsgiref", "xdrlib", "xml", "xmlrpc", "zipapp", "zipfile",
            "zipimport", "zlib", "zoneinfo", "posixpath", "ntpath", "genericpath", "opcode", "pipes",
            "msvcrt", "winreg", "winsound", "mailcap", "nntplib", "uu", "spwd", "nis", "ossaudiodev",
            "sre_compile", "sre_constants", "sre_parse", "imghdr", "lib2to3", "distutils", "smtpd",
            "idlelib", "this");

    /** Apache Airflow alone tracks about 20,000 paths, and 3,000 of them sit more than eight levels deep. */
    private static final int FIRST_PARTY_SCAN_MAX_DIRS = 200_000;
    private static final int FIRST_PARTY_SCAN_MAX_DEPTH = 12;
    private static final Set<String> SCAN_SKIP_DIRS = Set.of(
            "node_modules", "site-packages", "dist-packages", "venv", "__pycache__");

    @Override
    public String getId() {
        return "dependency";
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Path workspace = context.getWorkspace();
        Set<String> javaAllowedPrefixes = loadJavaDependencyPrefixes(workspace);
        Set<String> pyAllowed = loadPythonDependencies(workspace);
        Set<String> whitelist = getWhitelist(context);
        List<ChangedFile> changed = context.getDiff().getChangedFiles();
        Set<String> pyFirstParty = new HashSet<>();
        if (changed.stream().anyMatch(f -> f.getPath().endsWith(".py"))) {
            pyFirstParty.addAll(loadPythonFirstPartyPackages(workspace));
            pyFirstParty.addAll(srcLayoutPackages(workspace));
            pyFirstParty.addAll(changedPythonPackages(changed));
            pyFirstParty.addAll(topLevelDirectories(workspace));
        }
        Map<String, Set<String>> added = parseAddedLines(context.getDiff().getRawDiff());
        Map<Path, Set<String>> manifests = new HashMap<>();
        Map<Path, Set<String>> javaManifests = new HashMap<>();

        List<String> violations = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        for (ChangedFile file : context.getDiff().getChangedFiles()) {
            String path = file.getPath();
            String content = file.getContent();
            // Imports the change did not add were already accepted; only added lines are checked.
            Set<String> scope = null;
            if (!added.isEmpty() && file.getChangeType() != ChangedFile.ChangeType.ADDED) {
                scope = added.get(path.replace('\\', '/'));
                if (scope == null) {
                    continue;
                }
            }
            if (path.endsWith(".java")) {
                Set<String> allowed = nearestJavaPrefixes(workspace, path, javaAllowedPrefixes, javaManifests);
                checkJavaImports(content, path, allowed, whitelist, scope, violations, findings);
            } else if (path.endsWith(".py")) {
                Set<String> allowed = nearestPythonDependencies(workspace, path, pyAllowed, manifests);
                Set<String> firstParty = new HashSet<>(pyFirstParty);
                firstParty.addAll(siblingModules(workspace, path));
                checkPythonImports(content, path, allowed, whitelist, firstParty, scope, violations, findings);
            }
        }
        if (violations.isEmpty()) {
            return GateResult.pass(getId());
        }
        return GateResult.fail(getId(), String.join("\n", violations), findings);
    }

    private void checkJavaImports(String content, String path, Set<String> allowedPrefixes, Set<String> whitelist,
                                  Set<String> scope, List<String> violations, List<Finding> findings) {
        ParseResult<CompilationUnit> result = JAVA_PARSER.parse(content);
        if (!result.isSuccessful() || result.getResult().isEmpty()) {
            return;
        }
        String[] lines = content.split("\n", -1);
        for (ImportDeclaration imp : result.getResult().get().getImports()) {
            if (imp.isStatic()) continue;
            int at = imp.getRange().map(r -> r.begin.line).orElse(1);
            if (scope != null && !scope.contains(lines[at - 1].trim())) continue;
            String name = imp.getNameAsString();
            if (isJavaBuiltin(name)) continue;
            String pkg = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
            if (!isAllowed(pkg, allowedPrefixes, whitelist)) {
                String msg = String.format(
                        "Import '%s' in %s is not covered by declared dependencies (configure dependency gate whitelist if intentional)",
                        name, path);
                violations.add(msg);
                findings.add(Finding.atLine("dependency.unresolved-import", path, at, msg));
            }
        }
    }

    private void checkPythonImports(String content, String path, Set<String> allowed, Set<String> whitelist,
                                    Set<String> firstParty, Set<String> scope, List<String> violations,
                                    List<Finding> findings) {
        int lineNum = 0;
        boolean inString = false;
        for (String line : content.split("\n")) {
            lineNum++;
            // Code inside a triple-quoted string (a docstring, a Dag file fixture) is text.
            boolean startsInString = inString;
            Matcher quotes = TRIPLE_QUOTE.matcher(line);
            while (quotes.find()) inString = !inString;
            if (startsInString) continue;
            if (scope != null && !scope.contains(line.trim())) continue;
            Matcher m = PY_IMPORT.matcher(line);
            if (!m.find()) continue;
            String target = m.group(1) != null ? m.group(1) : m.group(2);
            // A relative import ("from . import x", "from ..pkg import y") always names first-party code.
            if (target.startsWith(".")) continue;
            String mod = target.split("\\.")[0];
            if (mod.equals("__future__") || mod.startsWith("_")) continue;
            if (PYTHON_STDLIB.contains(mod) || firstParty.contains(mod)) continue;
            // The test runner comes from the environment or a dev group, not the package manifest.
            if ((mod.equals("pytest") || mod.startsWith("pytest_"))
                    && PY_TEST_FILE.matcher(path.replace('\\', '/')).find()) continue;
            String modNorm = mod.replace("_", "-");
            if (!isAllowedPy(mod, modNorm, allowed, whitelist)) {
                String msg = String.format(
                        "Import '%s' in %s not in requirements.txt (configure dependency gate whitelist if intentional)",
                        mod, path);
                violations.add(msg);
                findings.add(Finding.atLine("dependency.unresolved-python-import", path, lineNum, msg));
                return;
            }
        }
    }

    private boolean isAllowedPy(String mod, String modNorm, Set<String> allowed, Set<String> whitelist) {
        if (whitelist.contains(mod) || whitelist.contains(modNorm)) return true;
        if (allowed.isEmpty()) return true;
        // The import name is a run of words of a declared distribution: "airflow" from
        // "apache-airflow", "pydantic_ai" from "pydantic-ai-slim".
        String words = "-" + modNorm.toLowerCase(Locale.ROOT) + "-";
        for (String pkg : allowed) {
            String pkgWords = "-" + pkg.toLowerCase(Locale.ROOT).replace('_', '-').replace('.', '-') + "-";
            // "pyjwt" provides "jwt", "pyyaml" provides "yaml".
            if (pkgWords.contains(words) || pkgWords.startsWith("-py") && pkgWords.substring(3).startsWith(words.substring(1))
                    || joinedWords(pkg, mod)) {
                return true;
            }
        }
        return false;
    }

    /** Two or more consecutive words of the distribution written as one: "opensearchpy" from "opensearch-py". */
    static boolean joinedWords(String pkg, String mod) {
        String target = mod.toLowerCase(Locale.ROOT).replace("_", "");
        String[] words = pkg.toLowerCase(Locale.ROOT).split("[-_.]+");
        for (int i = 0; i < words.length; i++) {
            StringBuilder run = new StringBuilder(words[i]);
            for (int j = i + 1; j < words.length && run.length() < target.length(); j++) {
                run.append(words[j]);
                if (run.toString().equals(target)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isJavaBuiltin(String name) {
        return JAVA_BUILTIN_PREFIXES.stream().anyMatch(name::startsWith);
    }

    private boolean isAllowed(String pkg, Set<String> allowedPrefixes, Set<String> whitelist) {
        if (whitelist.contains(pkg)) return true;
        if (allowedPrefixes.isEmpty()) return true;
        for (String prefix : allowedPrefixes) {
            if (pkg.equals(prefix) || pkg.startsWith(prefix + ".")) return true;
            if (prefix.startsWith(pkg + ".") || prefix.equals(pkg)) return true;
        }
        return false;
    }

    private Set<String> loadJavaDependencyPrefixes(Path workspace) {
        Set<String> allowed = new HashSet<>();
        Path pom = workspace.resolve("pom.xml");
        if (!Files.exists(pom)) return allowed;
        try {
            String xml = Files.readString(pom);
            String projectGroup = extractGroupId(xml);
            if (projectGroup != null) {
                allowed.addAll(KnownJavaPackageRoots.expandPrefixes(projectGroup, ""));
            }
            for (String[] ga : extractDependencies(xml)) {
                String g = ga[0];
                String a = ga[1];
                if (g != null && !g.isEmpty()) {
                    allowed.addAll(KnownJavaPackageRoots.expandPrefixes(g, a != null ? a : ""));
                }
            }
        } catch (Exception e) {
            log.debug("Could not load Maven dependencies from pom.xml", e);
        }
        return allowed;
    }

    /** Dependencies declared by every {@code pom.xml} between {@code path} and the workspace root. */
    Set<String> nearestJavaPrefixes(Path workspace, String path, Set<String> rootPrefixes, Map<Path, Set<String>> cache) {
        if (workspace == null) {
            return rootPrefixes;
        }
        Set<String> allowed = new HashSet<>(rootPrefixes);
        Path root = workspace.toAbsolutePath().normalize();
        Path dir = root.resolve(path).normalize().getParent();
        while (dir != null && dir.startsWith(root) && !dir.equals(root)) {
            Path d = dir;
            if (Files.isRegularFile(d.resolve("pom.xml"))) {
                allowed.addAll(cache.computeIfAbsent(d, this::loadJavaDependencyPrefixes));
            }
            dir = dir.getParent();
        }
        return allowed;
    }

    /** Non-hidden top-level folders are first-party import roots. */
    static Set<String> topLevelDirectories(Path workspace) {
        Set<String> names = new HashSet<>();
        if (workspace == null || !Files.isDirectory(workspace)) {
            return names;
        }
        java.io.File[] children = topLevelListFailureForTest
                ? null
                : workspace.toFile().listFiles(java.io.File::isDirectory);
        if (children == null) {
            return names;
        }
        for (java.io.File child : children) {
            String name = child.getName();
            if (!name.startsWith(".") && !SCAN_SKIP_DIRS.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }

    static String extractGroupId(String xml) {
        int parentStart = xml.indexOf("<parent>");
        String slice = xml;
        if (parentStart >= 0) {
            int parentEnd = xml.indexOf("</parent>", parentStart);
            if (parentEnd > parentStart) {
                slice = xml.substring(parentEnd + "</parent>".length());
            }
        }
        Matcher m = GROUP_ID_TAG.matcher(slice);
        if (m.find()) {
            return m.group(1).trim();
        }
        return null;
    }

    private List<String[]> extractDependencies(String xml) {
        List<String[]> result = new ArrayList<>();
        int pos = 0;
        while ((pos = xml.indexOf("<dependency>", pos)) >= 0) {
            int end = xml.indexOf("</dependency>", pos);
            if (end < 0) break;
            String block = xml.substring(pos, end);
            String g = extractTag(block, "groupId");
            String a = extractTag(block, "artifactId");
            if (g != null && a != null) {
                result.add(new String[]{g, a});
            }
            pos = end + 1;
        }
        return result;
    }

    private String extractTag(String block, String tag) {
        int i = block.indexOf("<" + tag + ">");
        if (i < 0) return null;
        int j = block.indexOf("</" + tag + ">", i);
        if (j < 0) return null;
        return block.substring(i + tag.length() + 2, j).trim();
    }

    /**
     * Dependencies declared by every pyproject.toml or requirements.txt between {@code path} and the
     * workspace root, plus the root's. Monorepos such as Apache Airflow declare each package's
     * dependencies next to that package, and the root workspace's dependencies are installed with it.
     */
    Set<String> nearestPythonDependencies(Path workspace, String path, Set<String> rootAllowed,
                                          Map<Path, Set<String>> cache) {
        if (workspace == null) {
            return rootAllowed;
        }
        Set<String> allowed = new HashSet<>(rootAllowed);
        Path root = workspace.toAbsolutePath().normalize();
        Path dir = root.resolve(path).normalize().getParent();
        while (dir != null && dir.startsWith(root) && !dir.equals(root)) {
            Path d = dir;
            if (hasPythonManifest(d)) {
                allowed.addAll(cache.computeIfAbsent(d, this::loadPythonDependencies));
            }
            dir = dir.getParent();
        }
        return allowed;
    }

    /**
     * Modules and packages next to {@code path} (a script imports them by bare name) and the names of
     * the directories above it inside the workspace (a file under {@code src/airflow/} imports
     * {@code airflow}; a test under {@code tests/unit/} imports {@code unit}).
     */
    static Set<String> siblingModules(Path workspace, String path) {
        Set<String> names = new HashSet<>();
        if (workspace == null) {
            return names;
        }
        for (Path p = Path.of(path).getParent(); p != null; p = p.getParent()) {
            names.add(p.getFileName().toString());
        }
        Path dir = workspace.resolve(path).getParent();
        java.io.File[] entries = dir == null ? null : dir.toFile().listFiles();
        for (java.io.File f : entries == null ? new java.io.File[0] : entries) {
            String n = f.getName();
            if (n.endsWith(".py")) {
                names.add(n.substring(0, n.length() - 3));
            } else if (f.isDirectory()) {
                names.add(n);
            }
        }
        return names;
    }

    /**
     * Directories under a {@code src/} directory at most three levels below the workspace
     * ({@code src/x}, {@code pkg/src/x}, {@code providers/http/src/x}). Namespace packages in a
     * src layout have no {@code __init__.py}, so the package scan does not find them.
     */
    static Set<String> srcLayoutPackages(Path workspace) {
        Set<String> names = new HashSet<>();
        if (workspace == null) {
            return names;
        }
        List<java.io.File> level = List.of(workspace.toFile());
        for (int depth = 0; depth < 3; depth++) {
            List<java.io.File> next = new ArrayList<>();
            for (java.io.File dir : level) {
                for (java.io.File child : directories(dir)) {
                    if (child.getName().equals("src")) {
                        directories(child).forEach(p -> names.add(p.getName()));
                    } else if (!child.getName().startsWith(".") && !child.getName().equals("node_modules")) {
                        next.add(child);
                    }
                }
            }
            level = next;
        }
        return names;
    }

    private static List<java.io.File> directories(java.io.File dir) {
        java.io.File[] children = dir.listFiles(java.io.File::isDirectory);
        return children == null ? List.of() : List.of(children);
    }

    /** Added ({@code +}) line texts per path, trimmed. Empty when the diff carries no hunks. */
    static Map<String, Set<String>> parseAddedLines(String rawDiff) {
        Map<String, Set<String>> map = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return map;
        }
        Set<String> current = null;
        for (String line : rawDiff.split("\n", -1)) {
            if (line.startsWith("+++ ")) {
                String rest = line.substring(4).trim();
                rest = rest.startsWith("b/") ? rest.substring(2) : rest;
                current = "/dev/null".equals(rest) ? null
                        : map.computeIfAbsent(rest.replace('\\', '/'), k -> new HashSet<>());
            } else if (current != null && line.startsWith("+")) {
                current.add(line.substring(1).trim());
            }
        }
        return map;
    }

    /**
     * Distribution names declared in a pyproject.toml: any {@code *dependencies = [...]} array,
     * arrays in {@code [project.optional-dependencies]} and {@code [dependency-groups]}, and the
     * keys of Poetry dependency tables.
     */
    static Set<String> pyprojectDependencies(String toml) {
        Set<String> out = new HashSet<>();
        String table = "";
        boolean inArray = false;
        for (String raw : toml.split("\n")) {
            String line = raw.trim();
            if (inArray) {
                addRequirements(line, out);
                inArray = !withoutStrings(line).contains("]");
                continue;
            }
            if (line.startsWith("[") && !line.contains("=")) {
                table = line.replaceAll("[\\[\\]\\s]", "");
                continue;
            }
            Matcher kv = TOML_KEY_VALUE.matcher(line);
            if (!kv.find()) {
                continue;
            }
            String key = kv.group(1).replace("\"", "");
            String value = kv.group(2);
            if (table.startsWith("tool.poetry") && table.endsWith("dependencies")) {
                out.add(key);
            } else if ((key.endsWith("dependencies") || table.endsWith("optional-dependencies")
                    || table.equals("dependency-groups")) && value.startsWith("[")) {
                addRequirements(value, out);
                inArray = !withoutStrings(value).contains("]");
            }
        }
        return out;
    }

    private static void addRequirements(String text, Set<String> out) {
        Matcher m = PY_REQUIREMENT.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
    }

    private static String withoutStrings(String text) {
        return text.replaceAll("\"[^\"]*\"|'[^']*'", "").replaceAll("#.*$", "");
    }

    /** Test hook: force the manifest directory listing to fail. */
    static boolean manifestListFailureForTest;
    /** Test hook: force a manifest file read to fail. */
    static boolean manifestReadFailureForTest;
    /** Test hook: force listing top-level folders to fail. */
    static boolean topLevelListFailureForTest;
    /** Test hook: force listing the requirements folder to fail. */
    static boolean requirementsListFailureForTest;

    static boolean hasPythonManifest(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return false;
        }
        try (var stream = Files.list(dir)) {
            if (manifestListFailureForTest) {
                throw new java.io.IOException("forced manifest list failure");
            }
            return stream.anyMatch(p -> Files.isRegularFile(p) && isPythonManifestName(p.getFileName().toString()));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isPythonManifestName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return (lower.startsWith("requirements") && (lower.endsWith(".txt") || lower.endsWith(".in")))
                || (lower.startsWith("constraints") && lower.endsWith(".txt"))
                || lower.equals("pyproject.toml")
                || lower.equals("setup.cfg")
                || lower.equals("setup.py")
                || PY_LOCKFILES.contains(lower)
                || (lower.startsWith("environment") && (lower.endsWith(".yml") || lower.endsWith(".yaml")));
    }

    private Set<String> loadPythonDependencies(Path workspace) {
        Set<String> allowed = new HashSet<>();
        if (workspace == null || !Files.isDirectory(workspace)) {
            return allowed;
        }
        try (var stream = Files.list(workspace)) {
            if (manifestListFailureForTest) {
                throw new java.io.IOException("forced manifest list failure");
            }
            stream.filter(Files::isRegularFile).forEach(p -> readPythonManifest(p, allowed));
        } catch (Exception e) {
            log.debug("Could not list Python manifests in {}", workspace, e);
        }
        Path requirements = workspace.resolve("requirements");
        if (Files.isDirectory(requirements)) {
            try (var stream = Files.list(requirements)) {
                if (requirementsListFailureForTest) {
                    throw new java.io.IOException("forced requirements list failure");
                }
                stream.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".txt"))
                        .forEach(p -> readPythonManifest(p, allowed));
            } catch (Exception e) {
                log.debug("Could not list requirements folder in {}", workspace, e);
            }
        }
        return allowed;
    }

    private void readPythonManifest(Path file, Set<String> allowed) {
        String name = file.getFileName().toString();
        boolean requirementsFolder = file.getParent() != null && file.getParent().getFileName() != null
                && file.getParent().getFileName().toString().equalsIgnoreCase("requirements")
                && name.toLowerCase(Locale.ROOT).endsWith(".txt");
        if (!isPythonManifestName(name) && !requirementsFolder) {
            return;
        }
        try {
            if (manifestReadFailureForTest) {
                throw new java.io.IOException("forced manifest read failure");
            }
            String content = Files.readString(file);
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".lock")) {
                // A lockfile lists every installed package, including those a package gets
                // through another dependency (pydantic through apache-airflow).
                Matcher m = LOCK_PACKAGE.matcher(content);
                while (m.find()) allowed.add(m.group(1));
            } else if (lower.endsWith(".txt") || lower.endsWith(".in") || requirementsFolder) {
                allowed.addAll(requirementsNames(content));
            } else if (lower.startsWith("environment")) {
                condaDependencies(content, allowed);
            } else if (lower.equals("setup.cfg")) {
                allowed.addAll(setupCfgNames(content));
            } else if (lower.equals("setup.py")) {
                allowed.addAll(setupPyNames(content));
            } else {
                allowed.addAll(pyprojectDependencies(content));
            }
        } catch (Exception e) {
            log.debug("Could not load Python dependencies from {}", name, e);
        }
    }

    static Set<String> requirementsNames(String content) {
        Set<String> out = new HashSet<>();
        for (String line : content.split("\n")) {
            String pkg = line.split("[=<>!]")[0].trim().replace("_", "-");
            if (!pkg.isEmpty() && !pkg.startsWith("#") && !pkg.startsWith("-")) {
                out.add(pkg);
            }
        }
        return out;
    }

    static Set<String> setupCfgNames(String content) {
        Set<String> out = new HashSet<>();
        if (content == null) {
            return out;
        }
        String table = "";
        boolean collecting = false;
        for (String raw : content.split("\n", -1)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                table = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.ROOT);
                collecting = false;
                continue;
            }
            boolean indented = raw.startsWith(" ") || raw.startsWith("\t");
            if (!indented && line.contains("=")) {
                int eq = line.indexOf('=');
                String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(eq + 1);
                collecting = "options.extras_require".equals(table)
                        || ("options".equals(table) && (key.equals("install_requires")
                        || key.equals("tests_require") || key.equals("setup_requires")));
                if (collecting) {
                    addSetupNames(value, out);
                }
                continue;
            }
            if (collecting) {
                addSetupNames(line, out);
            }
        }
        return out;
    }

    private static void addSetupNames(String text, Set<String> out) {
        for (String part : text.split("[,\\s]+")) {
            String pkg = part.trim();
            if (pkg.isEmpty() || pkg.startsWith("#")) {
                continue;
            }
            pkg = pkg.split("[=<>!~\\[]")[0];
            if (!pkg.isEmpty() && Character.isLetterOrDigit(pkg.charAt(0))) {
                out.add(pkg);
            }
        }
    }

    static void environmentNames(String content, Set<String> out) {
        condaDependencies(content, out);
    }

    static Set<String> setupPyNames(String content) {
        Set<String> out = new HashSet<>();
        Matcher m = PY_REQUIREMENT.matcher(content);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /** Package names from a conda environment file, including the nested pip list. */
    static void condaDependencies(String content, Set<String> out) {
        for (String line : content.split("\n")) {
            Matcher m = CONDA_DEP.matcher(line);
            if (!m.find()) {
                continue;
            }
            String name = m.group(1);
            if (!name.equalsIgnoreCase("pip")) {
                out.add(name);
            }
        }
    }

    /**
     * Python module names the repository itself defines, so imports of the project's own code are not
     * flagged as undeclared: every {@code name.py} and every package directory (one holding an
     * {@code __init__.py}) at any depth. Tests and scripts often reach such modules by adding their
     * directory to {@code sys.path} or through a conftest, so a module need not sit at an import root.
     * Hidden directories, virtualenvs, and installed-package trees are skipped so a local {@code .venv}
     * does not turn third-party packages into first-party names. The walk is bounded and never throws;
     * on any error it returns what it found so far.
     */
    Set<String> loadPythonFirstPartyPackages(Path workspace) {
        return loadPythonFirstPartyPackages(workspace, FIRST_PARTY_SCAN_MAX_DIRS);
    }

    /** Package-private overload so tests can force budget exhaustion and walk failures. */
    Set<String> loadPythonFirstPartyPackages(Path workspace, int maxDirs) {
        Set<String> modules = new HashSet<>();
        if (workspace == null || !Files.isDirectory(workspace)) {
            return modules;
        }
        int[] budget = {maxDirs};
        try {
            if (maxDirs < 0) {
                throw new java.io.IOException("forced first-party scan failure");
            }
            Files.walkFileTree(workspace, Set.of(), FIRST_PARTY_SCAN_MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (budget[0]-- <= 0) {
                        return FileVisitResult.TERMINATE;
                    }
                    String name = dir.equals(workspace) ? "" : dir.getFileName().toString();
                    return name.startsWith(".") || SCAN_SKIP_DIRS.contains(name)
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (budget[0]-- <= 0) {
                        return FileVisitResult.TERMINATE;
                    }
                    String name = file.getFileName().toString();
                    if (name.equals("__init__.py")) {
                        modules.add(file.getParent().getFileName().toString());
                    } else if (name.endsWith(".py")) {
                        modules.add(name.substring(0, name.length() - 3));
                    }
                    if (name.endsWith(".py")) {
                        // Namespace folders such as FastAPI's docs_src have no __init__.py, but
                        // imports still use the folder name: from docs_src.events import ...
                        for (Path dir = file.getParent(); dir != null && dir.startsWith(workspace)
                                && !dir.equals(workspace); dir = dir.getParent()) {
                            modules.add(dir.getFileName().toString());
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception e) {
            log.debug("First-party Python package scan stopped early", e);
        }
        return modules;
    }

    /**
     * Directories that directly hold a changed {@code .py} file. A change can add a package without an
     * {@code __init__.py} (a namespace package), and its own modules import it by that directory name.
     */
    static Set<String> changedPythonPackages(List<ChangedFile> files) {
        Set<String> names = new HashSet<>();
        for (ChangedFile file : files) {
            Path parent = Path.of(file.getPath()).getParent();
            if (file.getPath().endsWith(".py") && parent != null) {
                names.add(parent.getFileName().toString());
            }
        }
        return names;
    }

    @SuppressWarnings("unchecked")
    private Set<String> getWhitelist(AIVContext context) {
        Object v = context.getConfig().getGates().stream()
                .filter(g -> getId().equals(g.getId()))
                .findFirst()
                .map(AIVConfig.GateConfig::getConfig)
                .orElse(Map.of())
                .get("whitelist");
        if (v instanceof List<?> list) {
            Set<String> s = new HashSet<>();
            list.stream().filter(String.class::isInstance).map(String.class::cast).forEach(s::add);
            return s;
        }
        return Set.of();
    }
}
