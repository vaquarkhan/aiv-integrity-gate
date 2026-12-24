/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.ConfigProvider;
import io.github.vaquarkhan.aiv.port.DiffProvider;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoveragePolicyTest {

    private static Map<String, Object> allow(String rule, List<String> paths, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rule", rule);
        if (paths != null) {
            m.put("paths", paths);
        }
        m.put("reason", reason);
        return m;
    }

    private static Map<String, Object> policy(boolean require, List<?> allow) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("require_fully_checked", require);
        m.put("allow_not_checked", allow);
        return m;
    }

    /** Three unverified syntax files and one skipped jev check. */
    private static final AIVResult GAPS = new AIVResult(true, List.of(
            GateResult.advisory("syntax", "m", List.of(
                    Finding.atLine("syntax.unverified", "ui/pages/a.tsx", 1, "SKIPPED: no tsc"),
                    Finding.atLine("syntax.unverified", "ui/b.tsx", 1, "SKIPPED: no tsc"),
                    Finding.atLine("syntax.unverified", "src/c.ts", 1, "SKIPPED: no tsc"))),
            new GateResult("jev", true, "SKIPPED jev: key not set")), List.of());

    @Test
    void absentPolicyIsOff() {
        assertSame(CoveragePolicy.OFF, CoveragePolicy.parse(null));
        assertFalse(CoveragePolicy.parse(Map.of()).requireFullyChecked());
        assertFalse(CoveragePolicy.parse(Map.of("require_fully_checked", false)).requireFullyChecked());
    }

    @Test
    void unapprovedGapsFailTheCoverageGateAndApprovedOnesBecomeNotices() {
        CoveragePolicy p = CoveragePolicy.parse(policy(true,
                List.of(allow("syntax.unverified", List.of("ui/**/*.tsx"), "checked by the project tsc job"))));
        CoveragePolicy.Outcome o = p.evaluate(GAPS);
        assertFalse(o.gate().isPassed());
        assertTrue(o.gate().blocksCi());
        assertEquals("coverage-policy", o.gate().getGateId());
        assertTrue(o.gate().getMessage().startsWith("2 not-checked item(s) not approved"), o.gate().getMessage());
        List<Finding> f = o.gate().getFindings();
        assertEquals(List.of("src/c.ts", "(run)"), f.stream().map(Finding::getFilePath).toList());
        assertTrue(f.stream().allMatch(x -> "coverage-policy.not-checked".equals(x.getRuleId())));
        assertTrue(f.get(1).getMessage().startsWith("jev.skipped not approved by coverage_policy.allow_not_checked: jev: key not set"),
                f.get(1).getMessage());
        assertEquals(List.of(
                "[COVERAGE-ALLOWED] syntax ui/pages/a.tsx: no tsc (approved: checked by the project tsc job)",
                "[COVERAGE-ALLOWED] syntax ui/b.tsx: no tsc (approved: checked by the project tsc job)"), o.notices());
    }

    @Test
    void everyGapApprovedPassesAndPathlessAllowancesCoverFilelessChecks() {
        CoveragePolicy p = CoveragePolicy.parse(policy(true, List.of(
                allow("syntax.unverified", List.of("ui/**/*.tsx", "src/*.ts"), "tsc job"),
                allow("jev.skipped", null, "JEV runs in its own workflow"))));
        CoveragePolicy.Outcome o = p.evaluate(GAPS);
        assertTrue(o.gate().isPassed());
        assertEquals(4, o.notices().size());
        assertTrue(p.evaluate(new AIVResult(true, List.of(), List.of())).gate().isPassed());
    }

    @Test
    void pathAllowancesNeverMatchFilelessChecksOrSubstrings() {
        CoveragePolicy.Allowance a = new CoveragePolicy.Allowance("jev.skipped", List.of("**"), "r");
        CoveragePolicy p = new CoveragePolicy(true, List.of(a));
        assertFalse(p.evaluate(GAPS).gate().isPassed());
        assertTrue(CoveragePolicy.matchesAny("ui\\x\\a.tsx", List.of("ui/**/*.tsx")));
        assertFalse(CoveragePolicy.matchesAny("build/ui-tools/a.tsx", List.of("ui/**")));
        assertFalse(CoveragePolicy.matchesAny("src/a.ts", List.of("ui/**/*.tsx")));
    }

    @Test
    void malformedPolicyIsAConfigError() {
        assertRejected("x", "coverage_policy must be a mapping");
        assertRejected(Map.of("require", true), "coverage_policy: unknown key 'require'");
        assertRejected(Map.of("require_fully_checked", "yes"), "require_fully_checked must be true or false");
        assertRejected(Map.of("allow_not_checked", "syntax"), "allow_not_checked must be a list");
        assertRejected(policy(true, List.of("syntax")), "allow_not_checked[0] must be a mapping");
        assertRejected(policy(true, List.of(Map.of("rule", "r", "reason", "x", "why", "y"))), "unknown key 'why'");
        assertRejected(policy(true, List.of(Map.of("reason", "x"))), "allow_not_checked[0].rule is required");
        assertRejected(policy(true, List.of(Map.of("rule", "r", "reason", " "))), "allow_not_checked[0].reason is required");
        assertRejected(policy(true, List.of(allow("r", List.of(), "x"))), "paths must be a non-empty list of globs");
        assertRejected(policy(true, List.of(allow("r", List.of(" "), "x"))), "paths must be a non-empty list of globs");
        assertRejected(policy(true, List.of(Map.of("rule", "r", "paths", "ui/**", "reason", "x"))),
                "paths must be a non-empty list of globs");
        assertRejected(policy(true, List.of(allow("r", List.of("ui/[a"), "x"))), "invalid glob 'ui/[a'");
    }

    private static void assertRejected(Object raw, String expected) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CoveragePolicy.parse(raw));
        assertTrue(e.getMessage().contains(expected), e.getMessage());
    }

    private static int run(Map<String, Object> global, boolean doctor, List<AIVResult> out) {
        DiffProvider diff = (ws, base, head) -> new Diff(base, head, List.of(), "", 0, 0, "a@example.invalid", false);
        ConfigProvider config = ws -> new AIVConfig(List.of(
                new AIVConfig.GateConfig("pass", true, Map.of("skip_reason", "tool missing")),
                new AIVConfig.GateConfig("disabled", false, Map.of()),
                new AIVConfig.GateConfig("fail", false, Map.of()),
                new AIVConfig.GateConfig("afterfail", false, Map.of()),
                new AIVConfig.GateConfig("assert-files", false, Map.of()),
                new AIVConfig.GateConfig("default-enabled", false, Map.of()),
                new AIVConfig.GateConfig("doc-integrity", false, Map.of())), global);
        return new Orchestrator(diff, config, out::add).run(Paths.get("."), "main", "HEAD", doctor);
    }

    @Test
    void orchestratorFailsClosedOnUnapprovedGapsOnlyWhenRequired() {
        List<AIVResult> out = new ArrayList<>();
        assertEquals(0, run(Map.of(), false, out), "policy off: a skipped check still passes");
        assertTrue(out.get(0).getGateResults().stream().noneMatch(g -> "coverage-policy".equals(g.getGateId())));

        assertEquals(1, run(Map.of("coverage_policy", policy(true, List.of())), false, out));
        AIVResult failed = out.get(1);
        assertFalse(failed.isPassed());
        GateResult gate = failed.getGateResults().get(failed.getGateResults().size() - 1);
        assertEquals("coverage-policy", gate.getGateId());
        assertFalse(gate.isPassed());

        assertEquals(0, run(Map.of("coverage_policy", policy(true, List.of())), true, out), "doctor stays informational");
        assertEquals(0, run(Map.of("coverage_policy",
                policy(true, List.of(allow("pass.skipped", null, "tool runs elsewhere")))), false, out));
        AIVResult approved = out.get(3);
        assertTrue(approved.isPassed());
        assertTrue(approved.getNotices().contains(
                "[COVERAGE-ALLOWED] pass: tool missing (approved: tool runs elsewhere)"), approved.getNotices().toString());

        assertThrows(IllegalArgumentException.class,
                () -> run(Map.of("coverage_policy", Map.of("require_fully_checked", 1)), false, out));
    }
}
