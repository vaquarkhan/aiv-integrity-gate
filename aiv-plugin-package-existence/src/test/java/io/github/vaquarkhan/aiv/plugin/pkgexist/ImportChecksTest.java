/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.pkgexist;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A made-up package that is imported but never declared: 0 of 37 JS/Go cases were caught before this check. */
class ImportChecksTest {

    /** Repository stub: tracked files with content, and regexes that already match at the base commit. */
    private static final class FakeRepo implements ImportChecks.Repo {
        final Map<String, String> tracked = new HashMap<>();
        final List<String> usedAtBase = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        boolean git = true;

        @Override
        public List<String> files() {
            return git ? new ArrayList<>(tracked.keySet()) : null;
        }

        @Override
        public boolean usedAtBase(String regex) {
            asked.add(regex);
            return usedAtBase.stream().anyMatch(regex::contains);
        }

        @Override
        public String read(String path) {
            return tracked.get(path);
        }
    }

    private static ChangedFile added(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, content);
    }

    private static List<String> names(List<ImportChecks.Candidate> found) {
        return found.stream().map(c -> c.ecosystem() + ":" + c.name() + "@" + c.line()).collect(Collectors.toList());
    }

    private static List<ImportChecks.Candidate> find(FakeRepo repo, ChangedFile... files) {
        return ImportChecks.find(List.of(files), Map.of(), false, Set.of(), repo);
    }

    @Test
    void pythonKeepsOnlyNewThirdPartyImports() {
        String py = String.join("\n",
                "import os, sys",                          // 1 standard library
                "import yaml",                             // 2 known import name of PyYAML
                "from . import sibling",                   // 3 relative
                "from .pkg import x",                      // 4 relative
                "import _private",                         // 5 private / C extension
                "import zzmadeup_tensor as zt, json",      // 6 candidate
                "from zzghost.sub import thing",           // 7 candidate
                "def f():",
                "    \"\"\"Example:",                      // 9 docstring opens
                "    import zzdocstring_only",             // 10 inside a docstring
                "    \"\"\"",                              // 11 docstring closes
                "    import localmod",                     // 12 a tracked module
                "    import declared_pkg",                 // 13 in requirements.txt
                "    import established",                  // 14 already imported at base
                "x = 'import zzstring'");
        FakeRepo repo = new FakeRepo();
        repo.tracked.put("src/localmod.py", "");
        repo.tracked.put("requirements-dev.txt", "Declared.Pkg>=1.0\n");
        repo.tracked.put("big/pyproject.toml", null);
        repo.usedAtBase.add("established");
        assertEquals(List.of("pypi:zzmadeup_tensor@6", "pypi:zzghost@7"), names(find(repo, added("app/m.py", py))));
        assertTrue(repo.asked.get(0).startsWith("^[[:space:]]*(import|from)[[:space:]]+"), repo.asked.get(0));
    }

    @Test
    void javascriptKeepsOnlyNewRegistryPackages() {
        String js = String.join("\n",
                "import fs from 'node:fs';",                    // 1 runtime built-in
                "import path from 'path';",                     // 2 runtime built-in
                "import a from './a';",                         // 3 relative
                "import b from '@/components/b';",              // 4 alias
                "import zz from 'zzmadeup-http-kit';",          // 5 candidate
                "import { x } from '@zzscope/ghost/deep';",     // 6 candidate (scoped)
                "const y = require('zzmadeup-req');",           // 7 candidate
                "const z = await import('zzmadeup-dyn');",      // 8 candidate
                "export * from 'zzmadeup-reexport';",           // 9 candidate
                "import {",
                "  q,",
                "} from 'zzmadeup-multiline';",                 // 12 candidate
                "// import c from 'zzcomment';",                // 13 comment
                "/* import d from 'zzblock';",                  // 14 block comment
                "   import e from 'zzblock2';",                 // 15 still inside
                "*/",
                "import f from 'vs/base/common/x';",            // 17 a tracked folder (path alias)
                "import g from 'declared-lib/sub';",            // 18 in package.json
                "import h from '@app/feature';",                // 19 tsconfig paths alias
                "import i from 'Uppercase';",                   // 20 not an npm name
                "import j from 'https://esm.sh/x';",            // 21 URL
                "import 'zzmadeup-side-effect';",               // 22 candidate
                "import k from 'established-lib';");            // 23 used at base
        FakeRepo repo = new FakeRepo();
        repo.tracked.put("src/vs/base/common/x.ts", "");
        repo.tracked.put("package.json", "{\"dependencies\": {\"declared-lib\": \"^1\"}}");
        repo.tracked.put("web/tsconfig.json", "{\"compilerOptions\": {\"paths\": {\"@app/*\": [\"src/*\"]}}}");
        repo.usedAtBase.add("established-lib");
        assertEquals(List.of("npm:zzmadeup-http-kit@5", "npm:@zzscope/ghost@6", "npm:zzmadeup-req@7",
                        "npm:zzmadeup-dyn@8", "npm:zzmadeup-reexport@9", "npm:zzmadeup-multiline@12",
                        "npm:zzmadeup-side-effect@22"),
                names(find(repo, added("src/app.ts", js))));
        assertTrue(ImportChecks.jsMentions("'left-pad'", "left-pad"));
        assertFalse(ImportChecks.jsMentions("", "left-pad"));
    }

    @Test
    void goReportsImportsNoModuleProvides() {
        String go = String.join("\n",
                "package main",
                "import \"fmt\"",                                       // 2 standard library
                "import alias \"github.com/zzmadeup/single\"",          // 3 candidate
                "import (",
                "    \"os\"",
                "    \"example.com/own/internal/x\"",                   // 6 own module
                "    yaml \"gopkg.in/yaml.v3\"",                         // 7 required
                "    _ \"github.com/zzmadeup/block\" // side effect",    // 8 candidate
                "    \"github.com/established/lib\"",                    // 9 used at base
                ")",
                "var s = []string{",
                "    \"github.com/not/an-import\",",
                "}",
                "var t = \"github.com/zz/plain-string\"");
        FakeRepo repo = new FakeRepo();
        repo.tracked.put("go.mod", "module example.com/own\n\ngo 1.22\n\nrequire (\n\tgopkg.in/yaml.v3 v3.0.1 // indirect\n)\n"
                + "replace github.com/old/x => ../x\n");
        repo.usedAtBase.add("established");
        assertEquals(List.of("go:github.com/zzmadeup/single@3", "go:github.com/zzmadeup/block@8"),
                names(find(repo, added("cmd/main.go", go))));
        assertEquals(List.of("example.com/own", "gopkg.in/yaml.v3", "github.com/old/x"), ImportChecks.goModulePaths(
                "module example.com/own\ngo 1.22\nrequire (\n\tgopkg.in/yaml.v3 v3.0.1\n)\nreplace github.com/old/x => ../x\n"));

        FakeRepo noModule = new FakeRepo();
        noModule.tracked.put("main.go", "");
        assertTrue(find(noModule, added("cmd/main.go", go)).isEmpty(), "no go.mod: GOPATH-style repository, not judged");
    }

    @Test
    void commentExamplesDoNotBecomeImports() {
        String documentedGo = """
                package proto
                /*
                Example:
                    import (
                        \"github.com/gogo/protobuf/proto\"
                        pb \"./example.pb\"
                    )
                */
                import \"fmt\"
                var url = \"https://example.test//not-a-comment\"
                """;
        assertTrue(ImportChecks.extract("go", "vendor/proto/lib.go", documentedGo, Set.of(), true).isEmpty());
        String java = """
                package app;
                /* import com.fake.InBlock; */
                // import com.fake.OnLine;
                class A { String s = "// import com.fake.InString;"; }
                """;
        assertTrue(ImportChecks.extract("java", "src/main/java/app/A.java", java, Set.of(), true).isEmpty());
        String js = """
                /* import x from 'fake-block'; */
                // import y from 'fake-line';
                const s = "https://example.test//path";
                import z from 'real-package';
                """;
        assertEquals(List.of("npm:real-package@4"), names(ImportChecks.extract("javascript", "a.ts", js, Set.of(), true)));
        String masked = ImportChecks.withoutComments("/* x\n y */\nconst s='//keep'; // remove\n"
                + "const q=\"escaped \\\" // still string\"; // gone\n");
        assertEquals(4, masked.split("\n", -1).length - 1);
        assertTrue(masked.contains("'//keep'"));
        assertFalse(masked.contains("remove"));
    }

    @Test
    void javaChecksNewExternalClassesButNotBuiltinsLocalOrExistingImports() {
        String java = String.join("\n",
                "package app;",
                "import java.util.List;",
                "import jakarta.inject.Inject;",
                "import com.sun.net.httpserver.HttpServer;",
                "import static org.junit.jupiter.api.Assertions.assertTrue;",
                "import com.example.local.Helper;",
                "import com.example.local.Helper.Nested;",
                "import org.apache.commons.lang3.StringUtils;",
                "import com.zzaiv123.missing.Helper;",
                "class A {}");
        FakeRepo repo = new FakeRepo();
        repo.tracked.put("src/main/java/com/example/local/Helper.java", "package com.example.local;");
        repo.usedAtBase.add("org\\.apache\\.commons\\.lang3\\.StringUtils");
        assertEquals(List.of("maven-class:com.zzaiv123.missing.Helper@9"),
                names(find(repo, added("src/main/java/app/A.java", java))));
        assertEquals("com.example.local.Helper", ImportChecks.javaClass("src/main/java/com/example/local/Helper.java"));
        assertEquals("com.example.local.Helper", ImportChecks.javaClass("java/com/example/local/Helper.java"));
        assertNull(ImportChecks.javaClass("src/test/resources/X.java"));
        assertNull(ImportChecks.javaClass("src/main/java/module-info.java"));
        assertNull(ImportChecks.javaClass(null));
    }

    @Test
    void onlyAddedLinesOfSourceFilesAreRead() {
        FakeRepo repo = new FakeRepo();
        ChangedFile modified = new ChangedFile("app/m.py", ChangedFile.ChangeType.MODIFIED,
                "import zzold_ghost\nimport zznew_ghost\n");
        Map<String, Set<String>> addedLines = Map.of("app/m.py", Set.of("import zznew_ghost"));
        assertEquals(List.of("pypi:zznew_ghost@2"),
                names(ImportChecks.find(List.of(modified), addedLines, true, Set.of(), repo)));
        assertTrue(ImportChecks.find(List.of(modified), Map.of(), true, Set.of(), repo).isEmpty(), "no hunk for the file");
        assertTrue(ImportChecks.find(List.of(modified), addedLines, false, Set.of(), repo).isEmpty(), "no diff index");
        assertTrue(ImportChecks.find(List.of(modified), addedLines, true, Set.of("zznew_ghost"), repo).isEmpty(), "allow list");

        assertEquals(List.of("pypi:zzghost@1"), names(find(repo, added("vendor/lib/m.py", "import zzghost\n"))),
                "vendored source is checked because registry-confirmed nonexistence is advisory");
        assertEquals(List.of("npm:zzghost@1"), names(find(repo,
                added("types/x.d.ts", "import a from 'zzghost';\n"))), "type declarations participate in builds");
        assertTrue(find(repo, added("README.md", "import zzghost\n")).isEmpty(), "not source");
        assertTrue(find(repo, added("node_modules/x.ts", "import x from 'zzghost';\n")).isEmpty(), "installed dependency tree");
        assertTrue(find(repo, added("fixtures/x.py", "import zzghost\n")).isEmpty(), "fixture source");
        assertTrue(find(repo, new ChangedFile("a.py", ChangedFile.ChangeType.ADDED, null)).isEmpty(), "no content");
        assertNull(ImportChecks.language("Makefile"));

        repo.git = false;
        assertTrue(find(repo, added("app/n.py", "import zzghost\n")).isEmpty(), "not a git checkout: novelty unknown");
    }

    @Test
    void aChangeWithVeryManyNewNamesIsExaminedUpToTheCap() {
        StringBuilder py = new StringBuilder();
        for (int i = 0; i < ImportChecks.MAX_CANDIDATES + 5; i++) {
            py.append("import zzghost").append(i).append('\n');
        }
        FakeRepo repo = new FakeRepo();
        for (int i = 0; i < ImportChecks.MAX_CONFIG_FILES + 2; i++) {
            repo.tracked.put("svc" + i + "/requirements.txt", "x\n");
        }
        assertEquals(ImportChecks.MAX_CANDIDATES, find(repo, added("m.py", py.toString())).size());
    }

    @Test
    void helpersAndBundledLists() {
        assertEquals("(^|[^[:alnum:]_@/.-])left-pad\\.js([^[:alnum:]_.-]|$)",
                ImportChecks.basePattern(new ImportChecks.Candidate("npm", "left-pad.js", "a", 1)));
        assertTrue(ImportChecks.basePattern(new ImportChecks.Candidate("go", "a.io/b", "a", 1)).contains("a\\.io/b"));
        assertTrue(ImportChecks.mentions("x\nfoo-bar>=1\n", "foo-bar"));
        assertFalse(ImportChecks.mentions("foo-bar-baz\n", "foo-bar"));
        assertTrue(ImportChecks.under("a.io/b", "a.io/b") && ImportChecks.under("a.io/b/c", "a.io/b"));
        assertFalse(ImportChecks.under("a.io/bc", "a.io/b"));
        assertTrue(ImportChecks.resource("python-stdlib.txt").contains("asyncio"));
        assertTrue(ImportChecks.resource("python-import-names.txt").contains("yaml"));
        assertThrows(UncheckedIOException.class, () -> ImportChecks.resource("missing.txt"));
    }

    @Test
    void gateRatesUnknownImportsAdvisoryAndUnknownDeclarationsBlocking() {
        RegistryClient registry = (eco, name) -> name.contains("down") ? Optional.empty() : Optional.of(!name.contains("zz"));
        FakeRepo repo = new FakeRepo();
        repo.tracked.put("go.mod", "module example.com/own\n");
        PackageExistenceGate gate = new PackageExistenceGate(cfg -> registry, c -> repo);
        ChangedFile py = added("app/m.py", "import zzghost\nimport requests_new\nimport down_pkg\n");
        ChangedFile go = added("cmd/main.go", "package main\nimport \"github.com/zzmadeup/x\"\n");

        GateResult advisory = gate.evaluate(ctx(Map.of(), py, go));
        assertFalse(advisory.isPassed());
        assertFalse(advisory.blocksCi(), "an undeclared import alone never blocks");
        assertEquals(List.of(PackageExistenceGate.RULE_UNKNOWN_IMPORT, PackageExistenceGate.RULE_UNKNOWN_IMPORT,
                        PackageExistenceGate.RULE_UNVERIFIED),
                advisory.getFindings().stream().map(f -> f.getRuleId()).collect(Collectors.toList()));
        assertTrue(advisory.getMessage().contains("does not exist in the pypi registry"));
        assertTrue(advisory.getMessage().contains("no module in go.mod provides it"));

        GateResult mixed = gate.evaluate(ctx(Map.of(), py, added("requirements.txt", "zz-declared-ghost==1\n")));
        assertTrue(mixed.blocksCi());
        assertEquals(Set.of(PackageExistenceGate.RULE_UNKNOWN_IMPORT), mixed.getAdvisoryRules());

        GateResult real = gate.evaluate(ctx(Map.of(), added("app/ok.py", "import requests_new\n")));
        assertTrue(real.isPassed(), "a new import that exists in the registry passes");

        GateResult off = gate.evaluate(ctx(Map.of("check_imports", false), py, go));
        assertTrue(off.isPassed());
        assertEquals("OK", off.getMessage());
    }

    @Test
    void gitRepoReadsTrackedFilesAndTheBaseCommit(@TempDir Path dir) throws Exception {
        assertNull(new GitRepo(null, "HEAD").files());
        assertNull(new GitRepo(dir.resolve("no-such-folder"), "HEAD").files(), "git cannot start there");
        GitRepo outside = new GitRepo(dir, "HEAD");
        // The system temporary directory may itself be inside another Git checkout.
        outside.discoveryCeiling = dir.toRealPath().getParent();
        assertNull(outside.files(), "not a git checkout");
        assertTrue(outside.usedAtBase("x"), "not a git checkout: unknown counts as used");
        git(dir, "init", "-q");
        git(dir, "config", "user.email", "t@example.org");
        git(dir, "config", "user.name", "t");
        Files.writeString(dir.resolve("app.py"), "import requests\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("package.json"), "{\"dependencies\": {\"left-pad\": \"1\"}}", StandardCharsets.UTF_8);
        git(dir, "add", "-A");
        git(dir, "commit", "-q", "-m", "base");
        GitRepo repo = new GitRepo(dir, "HEAD");
        assertEquals(Set.of("app.py", "package.json"), Set.copyOf(repo.files()));
        assertTrue(repo.usedAtBase(ImportChecks.basePattern(new ImportChecks.Candidate("pypi", "requests", "a", 1))));
        assertFalse(repo.usedAtBase(ImportChecks.basePattern(new ImportChecks.Candidate("pypi", "zzghost", "a", 1))));
        assertTrue(repo.usedAtBase(ImportChecks.basePattern(new ImportChecks.Candidate("npm", "left-pad", "a", 1))));
        assertFalse(repo.usedAtBase(ImportChecks.basePattern(new ImportChecks.Candidate("npm", "zz-ghost", "a", 1))));
        // No usable base ref (a change proposed as JSON): the checkout's HEAD is the state before the change.
        for (String ref : new String[]{"no-such-ref", "--evil", " ", null}) {
            assertTrue(new GitRepo(dir, ref).usedAtBase("requests"), String.valueOf(ref));
            assertFalse(new GitRepo(dir, ref).usedAtBase("zzghost"), String.valueOf(ref));
        }
        assertTrue(new GitRepo(null, "HEAD").usedAtBase("x"), "no workspace: unknown counts as used");
        assertTrue(repo.read("package.json").contains("left-pad"));
        assertNull(repo.read("missing.json"));
        assertNull(repo.read("../outside.json"));
        assertNull(repo.read("bad\u0000name"));
        Files.writeString(dir.resolve("big.json"), "x".repeat((int) GitRepo.MAX_CONFIG_BYTES + 1), StandardCharsets.UTF_8);
        assertNull(repo.read("big.json"));
    }

    private static void git(Path dir, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertEquals(0, p.waitFor(), String.join(" ", command));
    }

    private static AIVContext ctx(Map<String, Object> cfg, ChangedFile... files) {
        AIVConfig config = new AIVConfig(List.of(new AIVConfig.GateConfig(PackageExistenceGate.ID, true, cfg)), Map.of());
        return new AIVContext(Path.of("."), new Diff("main", "HEAD", List.of(files), ""), config);
    }
}
