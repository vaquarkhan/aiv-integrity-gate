/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

import com.caoccao.javet.swc4j.enums.Swc4jMediaType;
import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TypeScript, TSX and JSX are parsed in-process; a parser that cannot run never turns into a block. */
class SwcSyntaxValidatorTest {

    private static final String VALID_TS = """
            enum Color { Red, Green }
            export class Point<T extends number> {
              constructor(private readonly x: T, public y?: T) {}
              @log() move(by: T): asserts by is T { return; }
            }
            function log(): MethodDecorator { return () => {}; }
            export const c = <const>["a"] satisfies readonly string[];
            """;
    private static final String VALID_TSX = """
            import * as React from "react";
            export function App<T,>({ items }: { items: T[] }) {
              return <ul>{items.map((i, k) => <li key={k}>{String(i)}</li>)}</ul>;
            }
            """;
    private static final String BROKEN_TS = "export function f(a: number {\n  return a;\n}\n";

    @Test
    void realParserAcceptsValidAndRejectsBrokenSources() {
        SwcSyntaxValidator swc = new SwcSyntaxValidator();
        assertTrue(swc.validate("a.ts", VALID_TS).valid(), () -> swc.validate("a.ts", VALID_TS).detail());
        assertFalse(swc.validate("a.ts", VALID_TS).skipped());
        assertTrue(swc.validate("a.tsx", VALID_TSX).valid(), () -> swc.validate("a.tsx", VALID_TSX).detail());
        assertTrue(swc.validate("a.jsx", "export const A = () => <div className=\"x\" />;\n").valid());
        assertTrue(swc.validate("a.mts", "export const a: number = 1;\n").valid());
        assertTrue(swc.validate("a.cts", "const a: number = 1;\nexport = a;\n").valid());
        assertTrue(swc.validate("a.d.ts", "declare const a: number;\nexport { a };\n").valid());

        ValidationResult broken = swc.validate("a.ts", BROKEN_TS);
        assertFalse(broken.valid());
        assertEquals(1, broken.line());
        assertTrue(broken.detail().startsWith("SyntaxError"), broken.detail());
        assertFalse(swc.validate("a.tsx", "export const A = () => <div>;\n").valid());
        assertFalse(swc.validate("a.ts", "const s = 'unterminated;\nconst t = 1;\n").valid());
    }

    @Test
    void parserThatCannotLoadIsReportedAsUnverifiedOnce() {
        AtomicInteger loads = new AtomicInteger();
        SwcSyntaxValidator none = new SwcSyntaxValidator(() -> {
            loads.incrementAndGet();
            throw new UnsatisfiedLinkError("no library for this platform");
        });
        ValidationResult r = none.validate("a.ts", BROKEN_TS);
        assertTrue(r.skipped());
        assertTrue(r.detail().contains("unavailable on this platform (UnsatisfiedLinkError)"), r.detail());
        assertTrue(none.validate("b.ts", BROKEN_TS).skipped());
        assertEquals(1, loads.get(), "the load is attempted once per run");
    }

    @Test
    void parserFailuresAndNonSyntaxErrorsNeverBlock() {
        SwcSyntaxValidator crashing = new SwcSyntaxValidator(() -> (source, kind) -> {
            throw new IllegalStateException("native call failed");
        });
        ValidationResult crashed = crashing.validate("a.ts", "x");
        assertTrue(crashed.skipped());
        assertTrue(crashed.detail().contains("IllegalStateException"));

        SwcSyntaxValidator other = new SwcSyntaxValidator(() -> (source, kind) -> "Transpile error: unsupported option");
        assertTrue(other.validate("a.ts", "x").skipped());
    }

    @Test
    @SuppressWarnings("removal")
    void fatalJvmErrorsPropagateDuringLoadingAndParsing() {
        for (Error fatal : List.of(new OutOfMemoryError("memory"), new StackOverflowError("stack"),
                new InternalError("vm"), new ThreadDeath())) {
            SwcSyntaxValidator loading = new SwcSyntaxValidator(() -> { throw fatal; });
            org.junit.jupiter.api.Assertions.assertSame(fatal,
                    org.junit.jupiter.api.Assertions.assertThrows(Error.class, () -> loading.validate("a.ts", VALID_TS)));

            SwcSyntaxValidator parsing = new SwcSyntaxValidator(() -> (source, kind) -> { throw fatal; });
            org.junit.jupiter.api.Assertions.assertSame(fatal,
                    org.junit.jupiter.api.Assertions.assertThrows(Error.class, () -> parsing.validate("a.ts", VALID_TS)));

            SwcSyntaxValidator wrappedLoading = new SwcSyntaxValidator(() -> {
                throw new ExceptionInInitializerError(fatal);
            });
            org.junit.jupiter.api.Assertions.assertSame(fatal,
                    org.junit.jupiter.api.Assertions.assertThrows(Error.class,
                            () -> wrappedLoading.validate("a.ts", VALID_TS)));

            SwcSyntaxValidator wrappedParsing = new SwcSyntaxValidator(() -> (source, kind) -> {
                throw new IllegalStateException("wrapped", fatal);
            });
            org.junit.jupiter.api.Assertions.assertSame(fatal,
                    org.junit.jupiter.api.Assertions.assertThrows(Error.class,
                            () -> wrappedParsing.validate("a.ts", VALID_TS)));
        }

        SwcSyntaxValidator linkage = new SwcSyntaxValidator(() -> (source, kind) -> {
            throw new UnsatisfiedLinkError("native symbol missing");
        });
        assertTrue(linkage.validate("a.ts", VALID_TS).skipped());

        IllegalStateException cyclic = new IllegalStateException("cycle");
        IllegalStateException second = new IllegalStateException("second", cyclic);
        cyclic.initCause(second);
        SwcSyntaxValidator cycle = new SwcSyntaxValidator(() -> { throw cyclic; });
        assertTrue(cycle.validate("a.ts", VALID_TS).skipped());
    }

    @Test
    void mapsPathsToMediaTypesAndReadsTheErrorLine() {
        assertEquals("tsx", SwcSyntaxValidator.kind("a.tsx"));
        assertEquals("jsx", SwcSyntaxValidator.kind("a.jsx"));
        assertEquals("mts", SwcSyntaxValidator.kind("a.mts"));
        assertEquals("cts", SwcSyntaxValidator.kind("a.cts"));
        assertEquals("dts", SwcSyntaxValidator.kind("a.d.ts"));
        assertEquals("ts", SwcSyntaxValidator.kind("a.ts"));
        assertEquals(Swc4jMediaType.Tsx, SwcSyntaxValidator.mediaType("tsx"));
        assertEquals(Swc4jMediaType.Jsx, SwcSyntaxValidator.mediaType("jsx"));
        assertEquals(Swc4jMediaType.Mts, SwcSyntaxValidator.mediaType("mts"));
        assertEquals(Swc4jMediaType.Cts, SwcSyntaxValidator.mediaType("cts"));
        assertEquals(Swc4jMediaType.Dts, SwcSyntaxValidator.mediaType("dts"));
        assertEquals(Swc4jMediaType.TypeScript, SwcSyntaxValidator.mediaType("ts"));
        assertEquals(173, SwcSyntaxValidator.line("SyntaxError: Unexpected eof\n | 173 | }\n at file:///main.js:173:4\n"));
        assertNull(SwcSyntaxValidator.line("SyntaxError: no position"));
    }

    @Test
    void gatePrefersTheInProcessParserAndFallsBackToNodeWhenItIsUnavailable() {
        AtomicInteger nodeCalls = new AtomicInteger();
        SourceValidator node = s -> {
            nodeCalls.incrementAndGet();
            return ValidationResult.ok();
        };
        SyntaxGate withParser = gate(node, (path, src) -> src.contains("broken")
                ? ValidationResult.fail(2, "SyntaxError: Unexpected token") : ValidationResult.ok());
        GateResult r = run(withParser, file("src/a.ts", "broken"), file("src/b.tsx", "broken"), file("src/c.cts", "fine"),
                file("src/d.jsx", "fine"), file("src/e.mts", "fine"));
        assertFalse(r.isPassed());
        assertEquals(2, r.getFindings().size());
        assertEquals(0, nodeCalls.get(), "a decisive parser result is final");

        SyntaxGate unavailable = gate(node, (path, src) -> ValidationResult.skipped("no native library"));
        GateResult fallback = run(unavailable, file("src/a.ts", "x"), file("src/b.tsx", "x"));
        assertTrue(fallback.isPassed());
        assertEquals(1, nodeCalls.get(), "only .ts falls back to the Node type eraser");
        assertEquals(1, fallback.getFindings().size(), "the .tsx file stays unverified");
        assertEquals("syntax.unverified", fallback.getFindings().get(0).getRuleId());

        // No in-process parser configured: the previous toolchain-only behavior.
        GateResult legacy = run(gate(node, null), file("src/a.ts", "x"), file("src/b.tsx", "x"));
        assertTrue(legacy.getMessage().contains("JSX/TSX requires a configured transform"));
    }

    private static SyntaxGate gate(SourceValidator node,
                                   java.util.function.BiFunction<String, String, ValidationResult> parser) {
        return new SyntaxGate(s -> ValidationResult.ok(), s -> ValidationResult.ok(), node, s -> ValidationResult.ok(),
                (ws, id) -> null, parser);
    }

    private static GateResult run(SyntaxGate gate, ChangedFile... files) {
        return gate.evaluate(new AIVContext(Path.of("."), new Diff("b", "h", List.of(files), ""),
                new AIVConfig(List.of(), Map.of())));
    }

    private static ChangedFile file(String path, String content) {
        return new ChangedFile(path, ChangedFile.ChangeType.ADDED, content, null, "100644", "100644", null,
                "b".repeat(40), ChangedFile.ObjectType.BLOB, ChangedFile.SourceCompleteness.COMPLETE,
                ChangedFile.Provenance.TRUSTED_GIT_ADAPTER);
    }
}
