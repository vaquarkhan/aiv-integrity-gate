/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.Objects;

/**
 * Records false-positive markings to a JSONL file for blind calibration.
 * Recording a false positive never alters or weakens the gate verdict.
 *
 * @author Vaquar Khan
 */
public final class FpCommand {

    static final String DEFAULT_OUTPUT = ".aiv/false-positives.jsonl";
    static final String USAGE = "Usage: aiv fp record --gate <gate-id> --rule <rule-id> --file <path> --line <n> "
            + "--reason <text> [--commit <sha>] [--reviewer <name>] [--output <path>]";

    private FpCommand() {
    }

    static int run(String[] args) {
        return run(args, Clock.systemUTC());
    }

    static int run(String[] args, Clock clock) {
        if (args.length == 0 || "--help".equals(args[0]) || "-h".equals(args[0])) {
            System.out.println(USAGE);
            return 0;
        }
        if (!"record".equals(args[0])) {
            System.err.println("Unknown fp subcommand: " + args[0]);
            System.err.println(USAGE);
            return 2;
        }
        RecordOptions opts;
        try {
            opts = parseRecordArgs(args);
        } catch (IllegalArgumentException e) {
            System.err.println("fp record: " + e.getMessage());
            System.err.println(USAGE);
            return 2;
        }
        String line = toJsonLine(opts, Objects.requireNonNull(clock).instant().toString());
        try {
            Path out = opts.output;
            Path parent = out.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    out,
                    line + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
            System.out.println("Recorded false positive to " + out);
            return 0;
        } catch (IOException e) {
            System.err.println("fp record: failed to write " + opts.output + ": " + e.getMessage());
            return 1;
        }
    }

    static RecordOptions parseRecordArgs(String[] args) {
        String gate = "";
        String rule = "";
        String file = "";
        String lineStr = "";
        String reason = "";
        String commit = "";
        String reviewer = "";
        Path output = Paths.get(DEFAULT_OUTPUT);

        for (int i = 1; i < args.length; i++) {
            String flag = args[i];
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            String val = args[++i];
            switch (flag) {
                case "--gate" -> gate = val;
                case "--rule" -> rule = val;
                case "--file" -> file = val;
                case "--line" -> lineStr = val;
                case "--reason" -> reason = val;
                case "--commit" -> commit = val;
                case "--reviewer" -> reviewer = val;
                case "--output" -> output = Paths.get(val);
                default -> throw new IllegalArgumentException("Unknown option: " + flag);
            }
        }
        if (gate.isBlank()) {
            throw new IllegalArgumentException("--gate is required");
        }
        if (rule.isBlank()) {
            throw new IllegalArgumentException("--rule is required");
        }
        if (file.isBlank()) {
            throw new IllegalArgumentException("--file is required");
        }
        if (reason.isBlank()) {
            throw new IllegalArgumentException("--reason is required");
        }
        int line;
        try {
            line = Integer.parseInt(lineStr);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--line must be a positive integer");
        }
        if (line < 1) {
            throw new IllegalArgumentException("--line must be >= 1");
        }
        return new RecordOptions(gate, rule, file, line, reason, commit, reviewer, output);
    }

    static String toJsonLine(RecordOptions opts, String recordedAt) {
        return "{\"schema_version\":\"1\""
                + ",\"recorded_at\":" + quote(recordedAt)
                + ",\"gate_id\":" + quote(opts.gate)
                + ",\"rule_id\":" + quote(opts.rule)
                + ",\"file\":" + quote(opts.file)
                + ",\"line\":" + opts.line
                + ",\"reason\":" + quote(opts.reason)
                + ",\"commit_sha\":" + quote(opts.commit)
                + ",\"reviewer\":" + quote(opts.reviewer)
                + "}";
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    record RecordOptions(
            String gate,
            String rule,
            String file,
            int line,
            String reason,
            String commit,
            String reviewer,
            Path output) {
    }
}
