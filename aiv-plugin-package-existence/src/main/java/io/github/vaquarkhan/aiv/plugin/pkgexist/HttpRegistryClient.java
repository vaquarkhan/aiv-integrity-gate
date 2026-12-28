/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.pkgexist;

import io.github.vaquarkhan.aiv.util.JsonLite;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * Registry lookups over HTTP. Package endpoints trust only 200 (exists) and 404 (does not exist). Java imports
 * use Maven Central's class index: a successful response is parsed and {@code response.numFound > 0} means the
 * fully-qualified class is present in at least one indexed artifact. Network errors, timeouts, 429, 5xx and a
 * malformed search response are unverified ({@link Optional#empty()}), never pass or fail.
 *
 * <p>Endpoints are overridable for tests, mirrors and proxies.
 */
public final class HttpRegistryClient implements RegistryClient {

    static final String DEFAULT_PYPI = "https://pypi.org/simple/";
    static final String DEFAULT_NPM = "https://registry.npmjs.org/";
    static final String DEFAULT_MAVEN = "https://repo1.maven.org/maven2/";
    static final String DEFAULT_MAVEN_SEARCH = "https://search.maven.org/solrsearch/select";

    /** Seam: maps a URL to its HTTP status, or throws. */
    @FunctionalInterface
    interface StatusFetcher {
        int status(String url) throws Exception;
    }

    /** Separate seam because class search must inspect JSON, not only status. */
    @FunctionalInterface
    interface ClassFetcher {
        Optional<Boolean> exists(String fullyQualifiedClass) throws Exception;
    }

    private final String pypiBase;
    private final String npmBase;
    private final String mavenBase;
    private final StatusFetcher fetcher;
    private final ClassFetcher classFetcher;

    public HttpRegistryClient(String pypiBase, String npmBase, String mavenBase, Duration timeout) {
        this(pypiBase, npmBase, mavenBase, null, timeout);
    }

    public HttpRegistryClient(String pypiBase, String npmBase, String mavenBase, String mavenSearchBase,
                              Duration timeout) {
        this(pypiBase, npmBase, mavenBase, mavenSearchBase, timeout, timeout);
    }

    public HttpRegistryClient(String pypiBase, String npmBase, String mavenBase, String mavenSearchBase,
                              Duration timeout, Duration classSearchTimeout) {
        Duration bounded = timeout == null ? Duration.ofSeconds(5) : timeout;
        Duration classBounded = classSearchTimeout == null ? Duration.ofSeconds(20) : classSearchTimeout;
        this.pypiBase = withSlash(pypiBase, DEFAULT_PYPI);
        this.npmBase = withSlash(npmBase, DEFAULT_NPM);
        this.mavenBase = withSlash(mavenBase, DEFAULT_MAVEN);
        this.fetcher = defaultFetcher(bounded);
        this.classFetcher = defaultClassFetcher(mavenSearchBase, classBounded);
    }

    /** Existing status-only test seam. Class searches are unverified because this seam has no response body. */
    HttpRegistryClient(String pypiBase, String npmBase, String mavenBase, StatusFetcher fetcher) {
        this(pypiBase, npmBase, mavenBase, fetcher, name -> Optional.empty());
    }

    HttpRegistryClient(String pypiBase, String npmBase, String mavenBase, StatusFetcher fetcher,
                       ClassFetcher classFetcher) {
        this.pypiBase = withSlash(pypiBase, DEFAULT_PYPI);
        this.npmBase = withSlash(npmBase, DEFAULT_NPM);
        this.mavenBase = withSlash(mavenBase, DEFAULT_MAVEN);
        this.fetcher = fetcher;
        this.classFetcher = classFetcher;
    }

    @Override
    public Optional<Boolean> exists(String ecosystem, String name) {
        if ("maven-class".equals(ecosystem)) {
            try {
                Optional<Boolean> answer = classFetcher.exists(name);
                return answer == null ? Optional.empty() : answer;
            } catch (Exception failed) {
                return Optional.empty();
            }
        }
        String url = urlFor(ecosystem, name);
        if (url == null) {
            return Optional.empty();
        }
        try {
            int status = fetcher.status(url);
            if (status == 200) {
                return Optional.of(true);
            }
            if (status == 404) {
                return Optional.of(false);
            }
            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    String urlFor(String ecosystem, String name) {
        switch (ecosystem) {
            case "pypi":
                return pypiBase + normalizePypi(name) + "/";
            case "npm":
                return npmBase + encodeNpm(name);
            case "maven": {
                int i = name.indexOf(':');
                if (i <= 0 || i == name.length() - 1) {
                    return null;
                }
                String group = name.substring(0, i).replace('.', '/');
                return mavenBase + group + "/" + name.substring(i + 1) + "/maven-metadata.xml";
            }
            default:
                return null;
        }
    }

    /** PEP 503 normalization: lowercase, runs of {@code -_.} collapse to a single {@code -}. */
    static String normalizePypi(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
    }

    static String encodeNpm(String name) {
        if (name.startsWith("@")) {
            int slash = name.indexOf('/');
            if (slash > 0) {
                return name.substring(0, slash) + "%2F"
                        + URLEncoder.encode(name.substring(slash + 1), StandardCharsets.UTF_8);
            }
        }
        return URLEncoder.encode(name, StandardCharsets.UTF_8);
    }

    private static String withSlash(String v, String dflt) {
        String s = (v == null || v.isBlank()) ? dflt : v.trim();
        return s.endsWith("/") ? s : s + "/";
    }

    static StatusFetcher defaultFetcher(Duration timeout) {
        Duration t = timeout == null ? Duration.ofSeconds(5) : timeout;
        HttpClient client = HttpClient.newBuilder().connectTimeout(t).followRedirects(HttpClient.Redirect.NORMAL).build();
        Function<String, HttpRequest> req = url -> HttpRequest.newBuilder(URI.create(url)).timeout(t)
                .header("User-Agent", "aiv-integrity-gate package-existence").GET().build();
        return url -> client.send(req.apply(url), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    static ClassFetcher defaultClassFetcher(String configuredBase, Duration timeout) {
        Duration t = timeout == null ? Duration.ofSeconds(5) : timeout;
        String base = configuredBase == null || configuredBase.isBlank() ? DEFAULT_MAVEN_SEARCH : configuredBase.trim();
        HttpClient client = HttpClient.newBuilder().connectTimeout(t).followRedirects(HttpClient.Redirect.NORMAL).build();
        return className -> {
            String query = URLEncoder.encode("fc:\"" + className + "\"", StandardCharsets.UTF_8);
            String join = base.contains("?") ? "&" : "?";
            URI uri = URI.create(base + join + "q=" + query + "&rows=0&wt=json");
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(t)
                    .header("User-Agent", "aiv-integrity-gate package-existence").GET().build();
            Exception lastFailure = null;
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    HttpResponse<String> response = client.send(request,
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    if (response.statusCode() == 200) {
                        Object count = JsonLite.get(JsonLite.parse(response.body()), "response", "numFound");
                        return count instanceof Number number ? Optional.of(number.longValue() > 0) : Optional.empty();
                    }
                    if (response.statusCode() != 429 && response.statusCode() < 500) return Optional.empty();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                } catch (Exception transientFailure) {
                    lastFailure = transientFailure;
                }
                if (attempt < 3) Thread.sleep(250L * attempt);
            }
            if (lastFailure != null) throw lastFailure;
            return Optional.empty();
        };
    }
}
