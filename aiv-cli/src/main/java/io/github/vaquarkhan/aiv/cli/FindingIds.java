/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.audit.HashChainAudit;
import io.github.vaquarkhan.aiv.model.Finding;

/**
 * Stable finding ids for the JSON reports and {@code aiv fp record}. The id is derived from the gate, rule,
 * file, line range and message, so the same finding in the same report always has the same id and a reader can
 * recompute it to check that a report was not edited.
 */
final class FindingIds {

    private FindingIds() {
    }

    static String of(String gateId, Finding f) {
        return of(gateId, f.getRuleId(), f.getFilePath(), f.getStartLine(),
                f.getEndLine() == null ? null : f.getEndLine().longValue(), f.getMessage());
    }

    static String of(String gateId, String ruleId, String file, long startLine, Long endLine, String message) {
        String material = nz(gateId) + '\u0000' + nz(ruleId) + '\u0000' + nz(file).replace('\\', '/') + '\u0000'
                + startLine + '\u0000' + (endLine == null ? "" : endLine.toString()) + '\u0000' + nz(message);
        return "f-" + HashChainAudit.sha256Hex(material).substring(0, 16);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
