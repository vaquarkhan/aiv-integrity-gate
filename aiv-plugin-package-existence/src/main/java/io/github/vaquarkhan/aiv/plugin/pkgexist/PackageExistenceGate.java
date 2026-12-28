/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.pkgexist;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * Hard gate: every package a change newly declares must exist in its public registry.
 *
 * <p>Why: current code models still invent package names. A newly declared name that a registry confirms does
 * not exist is either an install failure or a slopsquatting opening, and remains a hard finding. A new source
 * import with no local, manifest or base-commit explanation is weaker evidence: Python/npm and Java-class
 * names are checked against their public indexes, Go against {@code go.mod}, and the result is advisory only.
 *
 * <p>Honesty rule: a registry that cannot be reached is reported as {@code UNVERIFIED}, never as pass.
 * The gate still passes (precision-first) but says so in its message, and {@code strict: true} turns
 * UNVERIFIED into a failure for air-gap-aware pipelines.
 *
 * Config keys: {@code strict} (default false), {@code allow} (list of names never checked),
 * {@code check_imports} (default true), {@code pypi_url}, {@code npm_url}, {@code maven_url},
 * {@code maven_search_url}, {@code timeout_seconds} (default 5), {@code max_parallel} (default 8, maximum 16).
 */
public final class PackageExistenceGate implements QualityGate {

    public static final String ID = "package-existence";
    static final String RULE_UNKNOWN = "package-existence.unknown-package";
    static final String RULE_UNVERIFIED = "package-existence.unverified";
    /** Advisory: a newly imported package that nothing in the repository explains and no registry knows. */
    static final String RULE_UNKNOWN_IMPORT = "package-existence.unknown-import";

    private final Function<Map<String, Object>, RegistryClient> clientFactory;
    private final Function<AIVContext, ImportChecks.Repo> repoFactory;

    public PackageExistenceGate() {
        this(PackageExistenceGate::defaultClient);
    }

    PackageExistenceGate(Function<Map<String, Object>, RegistryClient> clientFactory) {
        this(clientFactory, c -> new GitRepo(c.getWorkspace(), c.getDiff().getBaseRef()));
    }

    PackageExistenceGate(Function<Map<String, Object>, RegistryClient> clientFactory,
                         Function<AIVContext, ImportChecks.Repo> repoFactory) {
        this.clientFactory = clientFactory;
        this.repoFactory = repoFactory;
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Map<String, Object> cfg = context.getConfig().findGate(ID).map(g -> g.getConfig()).orElse(Map.of());
        boolean strict = Boolean.TRUE.equals(cfg.get("strict"));
        Set<String> allow = lowerSet(cfg.get("allow"));

        Map<String, Set<String>> addedByPath = addedLinesByPath(context.getDiff().getRawDiff());
        boolean hasIndex = !addedByPath.isEmpty();

        List<DependencyDeclarations.Decl> decls = new ArrayList<>();
        List<String> declPaths = new ArrayList<>();
        for (ChangedFile f : context.getDiff().getChangedFiles()) {
            String path = norm(f.getPath());
            if (!DependencyDeclarations.isManifest(path)) {
                continue;
            }
            boolean fileIsAdded = f.getChangeType() == ChangedFile.ChangeType.ADDED;
            Set<String> added = addedByPath.getOrDefault(path, Set.of());
            if (!fileIsAdded && hasIndex && added.isEmpty()) {
                continue; // manifest listed but no hunk for it: nothing was added
            }
            // Without any diff index (in-memory diffs) a MODIFIED manifest is scanned whole: precision-first
            // is preserved because only registry-confirmed 404s fail.
            boolean scanWhole = fileIsAdded || !hasIndex;
            for (DependencyDeclarations.Decl d : DependencyDeclarations.extract(path, f.getContent(), added, scanWhole)) {
                if (allow.contains(d.name().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                decls.add(d);
                declPaths.add(path);
            }
        }
        List<ImportChecks.Candidate> imports = Boolean.FALSE.equals(cfg.get("check_imports")) ? List.of()
                : ImportChecks.find(context.getDiff().getChangedFiles(), addedByPath, hasIndex, allow,
                        repoFactory.apply(context));
        if (decls.isEmpty() && imports.isEmpty()) {
            return GateResult.pass(ID);
        }

        RegistryClient client = clientFactory.apply(cfg);
        int maxParallel = boundedParallel(cfg.get("max_parallel"), 8);
        Map<String, Lookup> lookups = new java.util.LinkedHashMap<>();
        for (ImportChecks.Candidate candidate : imports) {
            if (!"go".equals(candidate.ecosystem())) {
                lookups.putIfAbsent(candidate.ecosystem() + ":" + candidate.name(),
                        new Lookup(candidate.ecosystem(), candidate.name()));
            }
        }
        for (DependencyDeclarations.Decl declaration : decls) {
            lookups.putIfAbsent(declaration.ecosystem() + ":" + declaration.name(),
                    new Lookup(declaration.ecosystem(), declaration.name()));
        }
        Map<String, Optional<Boolean>> cache = lookupAll(client, lookups, maxParallel);
        List<Finding> unknown = new ArrayList<>();
        List<Finding> unknownImports = new ArrayList<>();
        List<Finding> unverified = new ArrayList<>();
        int confirmed = 0;
        for (ImportChecks.Candidate c : imports) {
            if ("go".equals(c.ecosystem())) {
                unknownImports.add(Finding.atLine(RULE_UNKNOWN_IMPORT, c.path(), c.line(),
                        "Import path '" + c.name() + "' is new in this change and no module in go.mod provides it"
                                + " (the build cannot resolve it; made-up or missing dependency)"));
                continue;
            }
            Optional<Boolean> exists = cache.getOrDefault(c.ecosystem() + ":" + c.name(), Optional.empty());
            if (exists.isEmpty()) {
                unverified.add(Finding.atLine(RULE_UNVERIFIED, c.path(), c.line(), "UNVERIFIED: registry for "
                        + registryName(c.ecosystem()) + " unreachable; could not confirm new import '" + c.name() + "' exists"));
            } else if (!exists.get()) {
                unknownImports.add(Finding.atLine(RULE_UNKNOWN_IMPORT, c.path(), c.line(),
                        "Import '" + c.name() + "' is new in this change, is not declared or defined in the repository,"
                                + " and does not exist in the " + registryName(c.ecosystem())
                                + " (made-up name or typo; slopsquatting risk)"));
            }
        }
        for (int i = 0; i < decls.size(); i++) {
            DependencyDeclarations.Decl d = decls.get(i);
            String key = d.ecosystem() + ":" + d.name();
            Optional<Boolean> exists = cache.getOrDefault(key, Optional.empty());
            String path = declPaths.get(i);
            if (exists.isEmpty()) {
                unverified.add(Finding.atLine(RULE_UNVERIFIED, path, d.line(),
                        "UNVERIFIED: registry for " + d.ecosystem() + " unreachable; could not confirm '" + d.name() + "' exists"));
            } else if (!exists.get()) {
                unknown.add(Finding.atLine(RULE_UNKNOWN, path, d.line(),
                        "Dependency '" + d.name() + "' does not exist in the " + d.ecosystem()
                                + " registry (hallucinated or typo; slopsquatting risk)"));
            } else {
                confirmed++;
            }
        }

        if (!unknown.isEmpty() || !unknownImports.isEmpty()) {
            List<Finding> all = new ArrayList<>(unknown);
            all.addAll(unknownImports);
            all.addAll(unverified);
            // A declared dependency that does not exist blocks. An undeclared import is advisory: the local
            // explanations are thorough but not a proof, so a human confirms it.
            return unknown.isEmpty() ? GateResult.advisory(ID, join(all), all)
                    : new GateResult(ID, false, join(all), true, all, Set.of(RULE_UNKNOWN_IMPORT));
        }
        if (!unverified.isEmpty()) {
            if (strict) {
                return GateResult.fail(ID, join(unverified), unverified);
            }
            return new GateResult(ID, true, "PASS with " + unverified.size() + " UNVERIFIED (registry unreachable); "
                    + confirmed + " confirmed. " + join(unverified), false, unverified);
        }
        return new GateResult(ID, true, confirmed + " newly declared dependenc" + (confirmed == 1 ? "y" : "ies")
                + " confirmed in registry", false, List.of());
    }

    record Lookup(String ecosystem, String name) {
    }

    /** Executes unique registry reads concurrently; output remains keyed deterministically by ecosystem/name. */
    static Map<String, Optional<Boolean>> lookupAll(RegistryClient client, Map<String, Lookup> lookups, int maxParallel) {
        Map<String, Optional<Boolean>> out = new java.util.LinkedHashMap<>();
        if (lookups.isEmpty()) return out;
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(maxParallel, lookups.size()), r -> {
            Thread thread = new Thread(r, "aiv-package-registry");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<String> keys = new ArrayList<>(lookups.keySet());
            List<Callable<Optional<Boolean>>> tasks = new ArrayList<>();
            for (String key : keys) {
                Lookup lookup = lookups.get(key);
                tasks.add(() -> {
                    try {
                        Optional<Boolean> answer = client.exists(lookup.ecosystem(), lookup.name());
                        return answer == null ? Optional.empty() : answer;
                    } catch (RuntimeException failed) {
                        return Optional.empty();
                    }
                });
            }
            List<Future<Optional<Boolean>>> futures = pool.invokeAll(tasks);
            for (int i = 0; i < keys.size(); i++) {
                try {
                    out.put(keys.get(i), futures.get(i).get());
                } catch (java.util.concurrent.ExecutionException failed) {
                    out.put(keys.get(i), Optional.empty());
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            for (String key : lookups.keySet()) out.putIfAbsent(key, Optional.empty());
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    static int timeoutSeconds(Object raw, int fallback, String name) {
        if (raw != null && !(raw instanceof Number)) {
            throw new IllegalArgumentException("package-existence." + name + " must be a number");
        }
        int value = raw instanceof Number number ? number.intValue() : fallback;
        if (value < 1 || value > 120) {
            throw new IllegalArgumentException("package-existence." + name + " must be between 1 and 120");
        }
        return value;
    }

    static int boundedParallel(Object raw, int fallback) {
        if (raw != null && !(raw instanceof Number)) {
            throw new IllegalArgumentException("package-existence.max_parallel must be a number");
        }
        int value = raw instanceof Number number ? number.intValue() : fallback;
        if (value < 1 || value > 16) {
            throw new IllegalArgumentException("package-existence.max_parallel must be between 1 and 16");
        }
        return value;
    }

    static RegistryClient defaultClient(Map<String, Object> cfg) {
        int timeout = timeoutSeconds(cfg.get("timeout_seconds"), 5, "timeout_seconds");
        int classTimeout = timeoutSeconds(cfg.get("maven_search_timeout_seconds"), 20,
                "maven_search_timeout_seconds");
        return new HttpRegistryClient(str(cfg.get("pypi_url")), str(cfg.get("npm_url")), str(cfg.get("maven_url")),
                str(cfg.get("maven_search_url")), Duration.ofSeconds(timeout), Duration.ofSeconds(classTimeout));
    }

    static Map<String, Set<String>> addedLinesByPath(String rawDiff) {
        Map<String, Set<String>> map = new HashMap<>();
        if (rawDiff == null || rawDiff.isBlank()) {
            return map;
        }
        String current = null;
        for (String line : rawDiff.split("\n", -1)) {
            if (line.startsWith("+++ ")) {
                String rest = line.substring(4).trim();
                if (rest.startsWith("b/")) {
                    rest = rest.substring(2);
                }
                current = "/dev/null".equals(rest) ? null : norm(rest);
                if (current != null) {
                    map.computeIfAbsent(current, k -> new HashSet<>());
                }
                continue;
            }
            if (current != null && line.startsWith("+") && !line.startsWith("+++")) {
                map.get(current).add(line.substring(1).trim());
            }
        }
        return map;
    }

    private static String join(List<Finding> fs) {
        List<String> msgs = new ArrayList<>();
        for (Finding f : fs) {
            msgs.add(f.getFilePath() + ":" + f.getStartLine() + " " + f.getMessage());
        }
        return String.join("\n", msgs);
    }

    private static Set<String> lowerSet(Object v) {
        Set<String> out = new HashSet<>();
        if (v instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    out.add(o.toString().toLowerCase(Locale.ROOT));
                }
            }
        }
        return out;
    }

    private static String registryName(String ecosystem) {
        return "maven-class".equals(ecosystem) ? "Maven Central class index" : ecosystem + " registry";
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    static String norm(String p) {
        return p == null ? "" : p.replace('\\', '/');
    }
}
