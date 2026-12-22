/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.adapter.github;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.vaquarkhan.aiv.model.AIVResult;
import io.github.vaquarkhan.aiv.model.GateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Vaquar Khan
 */
class StdoutReportPublisherTest {

    private ListAppender<ILoggingEvent> listAppender;

    @BeforeEach
    void attachListAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(StdoutReportPublisher.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logger.addAppender(listAppender);
        logger.setLevel(Level.INFO);
    }

    @Test
    void publishLogsReport() {
        var publisher = new StdoutReportPublisher();
        var result = new AIVResult(true, List.of(GateResult.pass("density")));
        publisher.publish(result);
        String output = listAppender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (a, b) -> a + b);
        assertTrue(output.contains("PASS"));
    }

    @Test
    void publishShowsFailWhenNotPassed() {
        var publisher = new StdoutReportPublisher();
        var result = new AIVResult(false, List.of(GateResult.fail("design", "forbidden")));
        publisher.publish(result);
        String output = listAppender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (a, b) -> a + b);
        assertTrue(output.contains("FAIL"));
    }

    @Test
    void publishPrintsNoticesToStdout() {
        var publisher = new StdoutReportPublisher();
        var result = new AIVResult(true, List.of(GateResult.pass("density")), List.of("large file skipped"));
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            publisher.publish(result);
        } finally {
            System.setOut(prev);
        }
        assertTrue(capture.toString(StandardCharsets.UTF_8).contains("WARN: large file skipped"));
    }

    @Test
    void publishShowsAdvisoryForNonBlockingFailure() {
        var publisher = new StdoutReportPublisher();
        var result = new AIVResult(true, List.of(GateResult.advisory("density", "low signal")));
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            publisher.publish(result);
        } finally {
            System.setOut(prev);
        }
        assertTrue(capture.toString(StandardCharsets.UTF_8).contains("ADVISORY"));
    }

    @Test
    void publishOmitsDashWhenGateMessageEmpty() {
        var publisher = new StdoutReportPublisher();
        var result = new AIVResult(true, List.of(new GateResult("g", true, "")));
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            publisher.publish(result);
        } finally {
            System.setOut(prev);
        }
        String text = capture.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("g: PASS"));
        assertFalse(text.contains("g: PASS -"));
    }

    @Test
    void quietSkipsStdoutAndInfoSummary() {
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            var publisher = new StdoutReportPublisher(true);
            publisher.publish(new AIVResult(true, List.of(GateResult.pass("density"))));
        } finally {
            System.setOut(prev);
        }
        assertEquals("", capture.toString(StandardCharsets.UTF_8).trim());
        assertTrue(listAppender.list.stream().map(ILoggingEvent::getFormattedMessage).noneMatch(m -> m.contains("AIV")));
    }

    @Test
    void publishListsNotCheckedPartsAndCapsTheList() {
        var findings = new java.util.ArrayList<io.github.vaquarkhan.aiv.model.Finding>();
        for (int i = 0; i < StdoutReportPublisher.MAX_NOT_CHECKED + 2; i++) {
            findings.add(io.github.vaquarkhan.aiv.model.Finding.atLine("syntax.unverified", "f" + i + ".ts", 1, "not verifiable"));
        }
        var result = new AIVResult(true, List.of(new GateResult("syntax", true, "x", false, findings)));
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            new StdoutReportPublisher().publish(result);
        } finally {
            System.setOut(prev);
        }
        String text = capture.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(text.contains("Overall: PASS\nNot checked: 22 files unverified (syntax)\n"), text);
        assertTrue(text.contains("  - syntax f0.ts: not verifiable\n"), text);
        assertFalse(text.contains("f20.ts"), text);
        assertTrue(text.contains("  - ... 2 more in the JSON report\n"), text);
        assertFalse(text.matches("(?s).*\\n\\s*\\w+:\\s*FAIL\\s*-.*"), "must not look like a failed gate line");
    }

    @Test
    void publishOmitsNotCheckedWhenEverythingWasChecked() {
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            new StdoutReportPublisher().publish(new AIVResult(true, List.of(
                    new GateResult("jev", true, "SKIPPED jev: key not set", false, List.of()))));
            new StdoutReportPublisher().publish(new AIVResult(true, List.of(GateResult.pass("density"))));
        } finally {
            System.setOut(prev);
        }
        String text = capture.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(text.contains("Not checked: 1 check skipped (jev)\n  - jev: key not set\n"), text);
        assertEquals(1, text.split("Not checked:", -1).length - 1, text);
    }

    @Test
    void publishPrintsDoctorHeaderWhenDoctorNoticePresent() {
        var publisher = new StdoutReportPublisher();
        var result = new AIVResult(true, List.of(GateResult.pass("density")),
                List.of("[DOCTOR] Informational run"));
        var capture = new ByteArrayOutputStream();
        PrintStream prev = System.out;
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            publisher.publish(result);
        } finally {
            System.setOut(prev);
        }
        assertTrue(capture.toString(StandardCharsets.UTF_8).contains("AIV Report (DOCTOR)"));
    }
}
