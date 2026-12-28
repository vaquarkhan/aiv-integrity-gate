/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.security;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.ChangedFile;
import io.github.vaquarkhan.aiv.model.Diff;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrivateKeyBodyTest {

    private static AIVContext ctx(String content) {
        return new AIVContext(Paths.get("."),
                new Diff("b", "h", List.of(new ChangedFile("k.txt", ChangedFile.ChangeType.ADDED, content)), ""),
                new AIVConfig(List.of(), Map.of()));
    }

    /** Assembled so this test source is not itself a PEM header plus key body. */
    private static String begin(String kind) {
        return "-----BEGIN " + kind + "PRIVATE KEY-----";
    }

    private static String body() {
        return "MII" + "EowIBAAKCAQEA";
    }

    private static String opensshBody() {
        return "b3BlbnNzaC1rZXkt" + "djEAAAAAB3NzaC1yc2E";
    }

    @Test
    void headerConstantAloneDoesNotBlock() {
        String header = begin("");
        var r = new SecurityGate().evaluate(ctx("PEM_HEADER = \"" + header + "\"\n"));
        assertTrue(r.isPassed(), r.getMessage());
        assertFalse(SecurityGate.hasKeyBody(new String[]{header}, 0, header.length()));
        assertFalse(SecurityGate.isKeyData(null));
        assertFalse(SecurityGate.isKeyData("short"));
    }

    @Test
    void inlineAndQuotedKeyBodiesAreRecognized() {
        String header = begin("");
        String[] inline = {header + body()};
        assertTrue(SecurityGate.hasInlineOrQuotedKeyBody(inline, 0, header.length()));
        assertTrue(SecurityGate.hasKeyBody(inline, 0, header.length()));

        String[] quoted = {header, "", "Proc-Type: 4,ENCRYPTED", "\"" + opensshBody() + "\""};
        assertTrue(SecurityGate.hasInlineOrQuotedKeyBody(quoted, 0, header.length()));

        String[] headerOnly = {header, "", "ordinary text"};
        assertFalse(SecurityGate.hasInlineOrQuotedKeyBody(headerOnly, 0, header.length()));
        String[] shortValue = {header + "abcd"};
        assertFalse(SecurityGate.hasInlineOrQuotedKeyBody(shortValue, 0, header.length()));
    }

    @Test
    void keyDataOnNextLineBlocks() {
        var r = new SecurityGate().evaluate(ctx(begin("RSA ") + "\n" + body() + "\n"));
        assertFalse(r.isPassed());
    }

    @Test
    void escapedNewlineAndQuotedBodyCount() {
        String escaped = "key = \"" + begin("") + "\\n" + body() + "\"";
        int headerEnd = escaped.indexOf(begin("")) + begin("").length();
        assertTrue(SecurityGate.hasKeyBody(new String[]{escaped}, 0, headerEnd));
        String[] quoted = {
                begin(""),
                "",
                "\"" + body() + "aaaaaaaaaaaaaaaaaaaaaaaa\""
        };
        assertTrue(SecurityGate.hasKeyBody(quoted, 0, quoted[0].length()));
    }

    @Test
    void encryptedPemSkipsProcType() {
        String[] lines = {
                begin("RSA "),
                "Proc-Type: 4,ENCRYPTED",
                "DEK-Info: DES-EDE3-CBC,ABC",
                "",
                body()
        };
        assertTrue(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
    }

    @Test
    void opensshAndLongBase64Count() {
        assertTrue(SecurityGate.isKeyData("b3BlbnNzaC1rZXkt" + "djEAAAAA"));
        assertTrue(SecurityGate.isKeyData("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmn"));
        String[] lines = {begin("OPENSSH "), opensshBody()};
        assertTrue(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
    }

    @Test
    void punctuationOnlyFollowingLineIsNotABody() {
        String[] lines = {begin(""), "", "\"", "'", "+", "\\", "not-key-data"};
        assertFalse(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
        var r = new SecurityGate().evaluate(ctx(String.join("\n", lines) + "\n"));
        assertTrue(r.isPassed(), r.getMessage());
    }

    @Test
    void encryptedPemSkipsQuotedBlankAfterHeaders() {
        String[] lines = {
                begin("RSA "),
                "Proc-Type: 4,ENCRYPTED",
                "\"\"",
                body()
        };
        assertTrue(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
    }
}
