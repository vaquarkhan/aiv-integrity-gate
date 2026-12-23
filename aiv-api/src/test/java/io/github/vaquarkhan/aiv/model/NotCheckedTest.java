/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Vaquar Khan
 */
class NotCheckedTest {

    @Test
    void cleanRunIsFullyChecked() {
        var result = new AIVResult(true, List.of(GateResult.pass("syntax"), GateResult.fail("invariant", "marker")));
        assertTrue(NotChecked.of(result).isEmpty());
        assertTrue(NotChecked.fullyChecked(result));
        assertEquals("", NotChecked.summary(List.of()));
        assertTrue(NotChecked.of(null).isEmpty());
    }

    @Test
    void collectsUnverifiedFindingsPerFileEvenWhenTheGatePassed() {
        var syntax = new GateResult("syntax", true, "web/a.tsx SKIPPED: not verifiable", false, List.of(
                Finding.atLine("syntax.unverified", "web/a.tsx", 1, "web/a.tsx SKIPPED: TypeScript not verifiable"),
                Finding.atLine("syntax.unverified", "web/b.ts", 1, "web/b.ts SKIPPED: TypeScript not verifiable")));
        var pkg = new GateResult("package-existence", true, "PASS with 2 UNVERIFIED", false, List.of(
                Finding.atLine("package-existence.unverified", "requirements.txt", 3, "UNVERIFIED: left-pad"),
                Finding.atLine("package-existence.unverified", "requirements.txt", 4, "UNVERIFIED: right-pad")));
        var items = NotChecked.of(new AIVResult(true, List.of(syntax, pkg)));

        assertEquals(4, items.size());
        assertEquals(new NotChecked.Item("syntax", "syntax.unverified", "web/a.tsx",
                "TypeScript not verifiable"), items.get(0));
        assertEquals("left-pad", items.get(2).reason());
        assertFalse(NotChecked.fullyChecked(new AIVResult(true, List.of(syntax))));
        assertEquals("3 files unverified (package-existence, syntax)", NotChecked.summary(items));
        assertEquals("1 file unverified (syntax)", NotChecked.summary(items.subList(0, 1)));
    }

    @Test
    void collectsSkippedChecksFromGateMessages() {
        var jev = new GateResult("jev", true, "SKIPPED jev: TYPESAFE_API_KEY not set", false, List.of());
        var external = new GateResult("external", true,
                "ruff: 0 findings; SKIPPED semgrep: tool not available (no such file); SKIPPED", false, List.of());
        var policy = new GateResult("change-policy", true,
                "0 change policies matched (0 blocking); skipped, facts unavailable: owners; labels", false, List.of());
        var multiLine = new GateResult("custom", false, "first\nSKIPPED: second line", true, List.of());
        var items = NotChecked.of(new AIVResult(false, List.of(jev, external, policy, multiLine)));

        assertEquals(List.of(
                new NotChecked.Item("jev", "jev.skipped", null, "TYPESAFE_API_KEY not set"),
                new NotChecked.Item("external", "external.skipped", null, "semgrep: tool not available (no such file)"),
                new NotChecked.Item("external", "external.skipped", null, "SKIPPED"),
                new NotChecked.Item("change-policy", "change-policy.skipped", null, "owners; labels"),
                new NotChecked.Item("custom", "custom.skipped", null, "second line")), items);
        assertEquals("5 checks skipped (change-policy, custom, external, jev)", NotChecked.summary(items));
        assertEquals("1 check skipped (jev)", NotChecked.summary(items.subList(0, 1)));
    }

    @Test
    void summaryCombinesFilesAndChecks() {
        var items = List.of(
                new NotChecked.Item("syntax", "syntax.unverified", "a.ts", "x"),
                new NotChecked.Item("jev", "jev.skipped", null, "y"),
                new NotChecked.Item("jev", "jev.skipped", null, "z"));
        assertEquals("1 file unverified (syntax); 2 checks skipped (jev)", NotChecked.summary(items));
    }

    @Test
    void fileReasonDropsPathAndPrefixButNeverReturnsEmpty() {
        assertEquals("TypeScript not verifiable", NotChecked.fileReason("a.ts", "a.ts SKIPPED: TypeScript not verifiable"));
        assertEquals("registry unreachable", NotChecked.fileReason("r.txt", "UNVERIFIED: registry unreachable"));
        assertEquals("other text", NotChecked.fileReason("a.ts", "other text"));
        assertEquals("SKIPPED", NotChecked.fileReason("a.ts", "SKIPPED"));
        assertEquals("a.ts SKIPPED:", NotChecked.fileReason("a.ts", "a.ts SKIPPED:"));
    }

    @Test
    void describeIsOneLine() {
        assertEquals("syntax a.ts: line one line two",
                NotChecked.describe(new NotChecked.Item("syntax", "syntax.unverified", "a.ts", "line one\r\nline two".replace("\r\n", "\n"))));
        assertEquals("jev: key  missing",
                NotChecked.describe(new NotChecked.Item("jev", "jev.skipped", null, "key\r\nmissing")));
    }

    @Test
    void itemRejectsNulls() {
        assertThrows(NullPointerException.class, () -> new NotChecked.Item(null, "r", null, "x"));
        assertThrows(NullPointerException.class, () -> new NotChecked.Item("g", null, null, "x"));
        assertThrows(NullPointerException.class, () -> new NotChecked.Item("g", "r", null, null));
    }

    @Test
    void privateConstructorForCoverage() throws Exception {
        var c = NotChecked.class.getDeclaredConstructor();
        assertTrue(java.lang.reflect.Modifier.isPrivate(c.getModifiers()));
        c.setAccessible(true);
        assertNotNull(c.newInstance());
    }
}
