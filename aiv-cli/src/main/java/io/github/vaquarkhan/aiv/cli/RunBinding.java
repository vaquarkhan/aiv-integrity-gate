/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.audit.HashChainAudit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a gate-run JSON report is bound to: the base and head commits, the digest of the resolved policy and an
 * evidence digest over both. For a git diff the commits identify the change; for {@code --diff-json} the digest
 * covers the diff file instead and the commits are null.
 */
final class RunBinding {

    private RunBinding() {
    }

    /**
     * @param policyMaterial {@link VerifyCommand#policyMaterial} of the configuration the run used
     * @param diffJsonFile   the {@code --diff-json} file, or null for a git diff
     */
    static Map<String, Object> of(Path workspace, String baseRef, String headRef, Path diffJsonFile,
                                  String policyMaterial) throws IOException {
        String baseSha = diffJsonFile == null ? EvidenceCommands.revParse(workspace, baseRef) : null;
        String headSha = diffJsonFile == null ? EvidenceCommands.revParse(workspace, headRef) : null;
        String subject = diffJsonFile != null
                ? "diff-json\u0000" + Files.readString(diffJsonFile, StandardCharsets.UTF_8)
                : "git\u0000" + (baseSha == null ? "" : baseSha) + "\u0000" + (headSha == null ? "" : headSha);
        Map<String, Object> binding = new LinkedHashMap<>();
        binding.put("base_sha", baseSha);
        binding.put("head_sha", headSha);
        binding.put("policy_digest", "sha256:" + HashChainAudit.sha256Hex(policyMaterial));
        binding.put("evidence_digest", "sha256:" + HashChainAudit.sha256Hex(subject + "\u0000" + policyMaterial));
        return binding;
    }
}
