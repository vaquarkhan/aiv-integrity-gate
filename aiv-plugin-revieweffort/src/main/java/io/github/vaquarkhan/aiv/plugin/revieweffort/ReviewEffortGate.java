/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.revieweffort;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.util.List;
import java.util.Map;

/**
 * Advisory size band for ordering a review queue. Default off. Never blocks.
 *
 * @author Vaquar Khan
 */
public final class ReviewEffortGate implements QualityGate {

    public static final String ID = "review-effort";

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Thresholds limits = Thresholds.from(context);
        Diff diff = context.getDiff();
        int files = diff.getChangedFiles().size();
        int lines = diff.getLinesAdded() + diff.getLinesDeleted();
        if (lines == 0) {
            lines = contentLines(diff.getChangedFiles());
        }
        String band;
        if (lines >= limits.highLines || files >= limits.highFiles) {
            band = "high-effort";
        } else if (lines <= limits.smallLines && files <= limits.smallFiles) {
            band = "fast-track";
        } else {
            band = "standard";
        }
        String message = band + " (" + lines + " changed lines across " + files + " files)";
        String rule = "review-effort." + band;
        return GateResult.advisory(ID, message, List.of(Finding.atLine(rule, "(diff)", 1, message)));
    }

    static int contentLines(List<ChangedFile> files) {
        int lines = 0;
        for (ChangedFile file : files) {
            if (file.getContent() != null && !file.getContent().isEmpty()) {
                lines += file.getContent().split("\n", -1).length;
            }
        }
        return lines;
    }

    record Thresholds(int highLines, int highFiles, int smallLines, int smallFiles) {
        static Thresholds from(AIVContext context) {
            Map<String, Object> cfg = context.getConfig().findGate(ID)
                    .map(AIVConfig.GateConfig::getConfig)
                    .orElse(Map.of());
            return new Thresholds(
                    number(cfg, "high_lines", 400),
                    number(cfg, "high_files", 20),
                    number(cfg, "small_lines", 20),
                    number(cfg, "small_files", 3));
        }

        private static int number(Map<String, Object> cfg, String key, int fallback) {
            Object raw = cfg.get(key);
            if (raw == null) {
                return fallback;
            }
            if (!(raw instanceof Number number) || number.intValue() < 0) {
                throw new IllegalArgumentException("review-effort." + key + " must be an integer >= 0");
            }
            return number.intValue();
        }
    }
}
