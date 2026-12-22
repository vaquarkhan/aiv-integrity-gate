/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * What a run did not check. A gate can pass while part of the change stayed unverified: a parser could not
 * read a TypeScript file, a package registry was unreachable, an external tool was missing, or the facts a
 * policy needs were unavailable. Every report lists these so that a pass is never read as "every file was
 * checked".
 *
 * <p>Gates report this in two shapes, and both are collected: a finding whose rule id ends in
 * {@code .unverified} (one per file), and a {@code SKIPPED ...} or {@code skipped, facts unavailable: ...}
 * note in the gate message (one per check, no file).
 *
 * @author Vaquar Khan
 */
public final class NotChecked {

    /** One unverified file or skipped check. {@code file} is {@code null} when the check has no file. */
    public record Item(String gateId, String ruleId, String file, String reason) {
        public Item {
            Objects.requireNonNull(gateId, "gateId");
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(reason, "reason");
        }
    }

    static final String UNVERIFIED_SUFFIX = ".unverified";
    static final String SKIPPED_PREFIX = "SKIPPED";
    static final String FACTS_UNAVAILABLE = "skipped, facts unavailable: ";

    private NotChecked() {
    }

    /** Items in gate order; empty when the run checked everything it was configured to check. */
    public static List<Item> of(AIVResult result) {
        List<Item> items = new ArrayList<>();
        if (result == null) {
            return items;
        }
        for (GateResult gate : result.getGateResults()) {
            boolean perFile = false;
            for (Finding f : gate.getFindings()) {
                if (f.getRuleId().endsWith(UNVERIFIED_SUFFIX)) {
                    items.add(new Item(gate.getGateId(), f.getRuleId(), f.getFilePath(),
                            fileReason(f.getFilePath(), f.getMessage())));
                    perFile = true;
                }
            }
            if (!perFile) {
                addSkippedChecks(gate, items);
            }
        }
        return List.copyOf(items);
    }

    /** True when nothing was left unverified or skipped. */
    public static boolean fullyChecked(AIVResult result) {
        return of(result).isEmpty();
    }

    /**
     * One line for summaries, for example {@code 2 files unverified (syntax); 1 check skipped (jev)}.
     * Empty when {@code items} is empty.
     */
    public static String summary(List<Item> items) {
        Set<String> files = new LinkedHashSet<>();
        Set<String> fileGates = new TreeSet<>();
        Set<String> checkGates = new TreeSet<>();
        int checks = 0;
        for (Item item : items) {
            if (item.file() == null) {
                checks++;
                checkGates.add(item.gateId());
            } else {
                files.add(item.gateId() + '\u0000' + item.file());
                fileGates.add(item.gateId());
            }
        }
        List<String> parts = new ArrayList<>();
        if (!files.isEmpty()) {
            parts.add(count(files.size(), "file") + " unverified (" + String.join(", ", fileGates) + ")");
        }
        if (checks > 0) {
            parts.add(count(checks, "check") + " skipped (" + String.join(", ", checkGates) + ")");
        }
        return String.join("; ", parts);
    }

    /** {@code gate file: reason} or {@code gate: reason}, one line. */
    public static String describe(Item item) {
        String where = item.file() == null ? item.gateId() : item.gateId() + " " + item.file();
        return where + ": " + item.reason().replace('\r', ' ').replace('\n', ' ');
    }

    /** Drops the file path and the {@code SKIPPED:} / {@code UNVERIFIED:} prefix that gates put in front of the reason. */
    static String fileReason(String file, String message) {
        String reason = message.startsWith(file + " ") ? message.substring(file.length() + 1) : message;
        reason = reason.replaceFirst("^(?:SKIPPED|UNVERIFIED)\\s*:?\\s*", "");
        return reason.isEmpty() ? message : reason;
    }

    private static void addSkippedChecks(GateResult gate, List<Item> items) {
        String message = gate.getMessage();
        String ruleId = gate.getGateId() + ".skipped";
        int facts = message.indexOf(FACTS_UNAVAILABLE);
        if (facts >= 0) {
            items.add(new Item(gate.getGateId(), ruleId, null,
                    message.substring(facts + FACTS_UNAVAILABLE.length()).trim()));
            message = message.substring(0, facts);
        }
        for (String part : message.split("\\R|; ")) {
            String note = part.trim();
            if (note.startsWith(SKIPPED_PREFIX)) {
                String reason = note.substring(SKIPPED_PREFIX.length()).replaceFirst("^[:\\s]+", "");
                if (reason.startsWith(gate.getGateId() + ": ")) {
                    reason = reason.substring(gate.getGateId().length() + 2);
                }
                items.add(new Item(gate.getGateId(), ruleId, null, reason.isEmpty() ? note : reason));
            }
        }
    }

    private static String count(int n, String noun) {
        return n + " " + noun + (n == 1 ? "" : "s");
    }
}
