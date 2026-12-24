/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.cli;

import io.github.vaquarkhan.aiv.audit.HashChainAudit;
import io.github.vaquarkhan.aiv.util.JsonLite;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Records reviewer verdicts on findings to a JSONL file that {@code aiv report --false-positive-log} reads for
 * calibration. Recording a verdict never alters or weakens the gate verdict.
 *
 * <p>{@code record --report} (schema 2) binds the verdict to one finding of one JSON report: the finding must be
 * in the report with a matching id, and the record carries the report's evidence digest, policy digest and head
 * commit. The same finding of the same evidence is recorded once. The flag form without {@code --report}
 * (schema 1) is kept for compatibility and is not bound to a run.
 *
 * @author Vaquar Khan
 */
public final class FpCommand {

    static final String DEFAULT_OUTPUT = ".aiv/false-positives.jsonl";
    static final String USAGE = "Usage: aiv fp record --report <aiv-report.json> --finding-id <id> --verdict fp|tp"
            + " --reason <text> [--reviewer <name>] [--commit <sha>] [--output <path>]\n"
            + "       aiv fp record --gate <gate-id> --rule <rule-id> --file <path> --line <n> --reason <text>"
            + " [--commit <sha>] [--reviewer <name>] [--output <path>]   (legacy, not bound to a report)";

    /** Serializes appends within one JVM; {@link FileLock} serializes them across processes. */
    private static final Object APPEND_LOCK = new Object();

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
        if (java.util.Arrays.asList(args).contains("--report")) {
            return recordBound(args, clock);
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
            append(opts.output, null, null, line);
            System.out.println("Recorded false positive to " + opts.output);
            return 0;
        } catch (IOException | IllegalStateException e) {
            System.err.println("fp record: failed to write " + opts.output + ": " + e.getMessage());
            return 1;
        }
    }

    static int recordBound(String[] args, Clock clock) {
        BoundOptions o;
        try {
            o = parseBoundArgs(args);
        } catch (IllegalArgumentException e) {
            System.err.println("fp record: " + e.getMessage());
            System.err.println(USAGE);
            return 2;
        }
        String text;
        Object doc;
        try {
            text = Files.readString(o.report, StandardCharsets.UTF_8);
            doc = JsonLite.parse(text);
        } catch (IOException | RuntimeException e) {
            System.err.println("fp record: cannot read JSON report " + o.report + ": " + e.getMessage());
            return 2;
        }
        String evidence = JsonLite.str(JsonLite.get(doc, "evidence_digest"));
        String policy = JsonLite.str(JsonLite.get(doc, "policy_digest"));
        policy = policy != null ? policy : JsonLite.str(JsonLite.get(doc, "policy", "digest"));
        if (evidence == null || policy == null) {
            System.err.println("fp record: " + o.report + " has no evidence_digest or policy digest; write it with"
                    + " --output-json or aiv verify from AIV 3.0.5 or later");
            return 2;
        }
        String reportHead = JsonLite.str(JsonLite.get(doc, "head_sha"));
        if (reportHead != null && !o.commit.isEmpty() && !reportHead.equals(o.commit)) {
            System.err.println("fp record: --commit " + o.commit + " differs from the report head_sha " + reportHead);
            return 2;
        }
        String head = reportHead != null ? reportHead : o.commit.isEmpty() ? null : o.commit;
        if (head == null) {
            System.err.println("fp record: " + o.report + " has no head_sha; pass --commit <sha>");
            return 2;
        }
        Map<String, Object> record = null;
        for (Object g : JsonLite.list(JsonLite.get(doc, "gates"))) {
            String gateId = JsonLite.str(JsonLite.get(g, "id"));
            for (Object f : JsonLite.list(JsonLite.get(g, "findings"))) {
                String rule = JsonLite.str(JsonLite.get(f, "rule_id"));
                String file = JsonLite.str(JsonLite.get(f, "file"));
                long start = JsonLite.get(f, "start_line") instanceof Number n ? n.longValue() : 0L;
                Long end = JsonLite.get(f, "end_line") instanceof Number n ? n.longValue() : null;
                String message = JsonLite.str(JsonLite.get(f, "message"));
                String id = FindingIds.of(gateId, rule, file, start, end, message);
                String stored = JsonLite.str(JsonLite.get(f, "finding_id"));
                if (!o.findingId.equals(id) && !o.findingId.equals(stored)) {
                    continue;
                }
                if (!o.findingId.equals(id) || (stored != null && !stored.equals(id))) {
                    System.err.println("fp record: finding " + o.findingId + " does not match its content in "
                            + o.report + "; the report was edited");
                    return 1;
                }
                record = new LinkedHashMap<>();
                record.put("schema_version", "2");
                record.put("recorded_at", Objects.requireNonNull(clock).instant().toString());
                record.put("verdict", o.verdict);
                record.put("finding_id", id);
                record.put("gate_id", gateId);
                record.put("rule_id", rule);
                record.put("file", file);
                record.put("start_line", start);
                record.put("end_line", end);
                record.put("message", message);
                record.put("evidence_digest", evidence);
                record.put("policy_digest", policy);
                record.put("head_sha", head);
                record.put("report_sha256", "sha256:" + HashChainAudit.sha256Hex(text));
                record.put("reason", o.reason);
                record.put("reviewer", o.reviewer);
                break;
            }
            if (record != null) {
                break;
            }
        }
        if (record == null) {
            System.err.println("fp record: finding " + o.findingId + " is not in " + o.report);
            return 1;
        }
        try {
            String duplicate = append(o.output, o.findingId, evidence, JsonLite.write(record));
            if (duplicate != null) {
                System.err.println("fp record: finding " + o.findingId + " of " + evidence + " is already recorded in "
                        + o.output + " (" + duplicate + ")");
                return 1;
            }
            System.out.println("Recorded " + o.verdict + " for " + o.findingId + " (" + record.get("rule_id") + " "
                    + record.get("file") + ":" + record.get("start_line") + ") to " + o.output);
            return 0;
        } catch (IOException | IllegalStateException e) {
            System.err.println("fp record: failed to write " + o.output + ": " + e.getMessage());
            return 1;
        }
    }

    /**
     * Appends {@code line} under an exclusive lock. With a {@code findingId}, an existing schema 2 record for the
     * same finding and evidence digest is returned as "verdict at time" and nothing is written.
     */
    static String append(Path out, String findingId, String evidence, String line) throws IOException {
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        synchronized (APPEND_LOCK) {
            try (FileChannel ch = FileChannel.open(out, StandardOpenOption.CREATE, StandardOpenOption.READ,
                    StandardOpenOption.WRITE); FileLock ignored = ch.lock()) {
                if (findingId != null) {
                    ByteBuffer buf = ByteBuffer.allocate((int) ch.size());
                    int read;
                    do {
                        read = ch.read(buf);
                    } while (read >= 0 && buf.hasRemaining());
                    String[] lines = new String(buf.array(), StandardCharsets.UTF_8).split("\n");
                    for (int i = 0; i < lines.length; i++) {
                        if (lines[i].isBlank()) {
                            continue;
                        }
                        Object r;
                        try {
                            r = JsonLite.parse(lines[i]);
                        } catch (RuntimeException e) {
                            throw new IllegalStateException("line " + (i + 1) + " is not JSON");
                        }
                        if (findingId.equals(JsonLite.str(JsonLite.get(r, "finding_id")))
                                && evidence.equals(JsonLite.str(JsonLite.get(r, "evidence_digest")))) {
                            return JsonLite.str(JsonLite.get(r, "verdict")) + " at "
                                    + JsonLite.str(JsonLite.get(r, "recorded_at"));
                        }
                    }
                }
                ByteBuffer data = ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8));
                ch.position(ch.size());
                while (data.hasRemaining()) {
                    ch.write(data);
                }
                return null;
            }
        }
    }

    static BoundOptions parseBoundArgs(String[] args) {
        Map<String, String> o = new LinkedHashMap<>();
        for (int i = 1; i < args.length; i++) {
            String flag = args[i];
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            switch (flag) {
                case "--report", "--finding-id", "--verdict", "--reason", "--reviewer", "--commit", "--output" -> {
                    if (o.put(flag, args[++i]) != null) {
                        throw new IllegalArgumentException(flag + " given more than once");
                    }
                }
                default -> throw new IllegalArgumentException("Unknown option with --report: " + flag);
            }
        }
        for (String required : new String[] {"--report", "--finding-id", "--verdict", "--reason"}) {
            if (o.getOrDefault(required, "").isBlank()) {
                throw new IllegalArgumentException(required + " is required");
            }
        }
        String verdict = o.get("--verdict").trim();
        if (!verdict.equals("fp") && !verdict.equals("tp")) {
            throw new IllegalArgumentException("--verdict must be fp or tp");
        }
        return new BoundOptions(Paths.get(o.get("--report")), o.get("--finding-id").trim(), verdict,
                o.get("--reason"), o.getOrDefault("--reviewer", ""), o.getOrDefault("--commit", "").trim(),
                Paths.get(o.getOrDefault("--output", DEFAULT_OUTPUT)));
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

    record BoundOptions(
            Path report,
            String findingId,
            String verdict,
            String reason,
            String reviewer,
            String commit,
            Path output) {
    }
}
