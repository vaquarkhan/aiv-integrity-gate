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

    @Test
    void headerConstantAloneDoesNotBlock() {
        var r = new SecurityGate().evaluate(ctx("PEM_HEADER = \"-----BEGIN PRIVATE KEY-----\"\n"));
        assertTrue(r.isPassed(), r.getMessage());
        assertFalse(SecurityGate.hasKeyBody(new String[]{"-----BEGIN PRIVATE KEY-----"}, 0, 27));
        assertFalse(SecurityGate.isKeyData(null));
        assertFalse(SecurityGate.isKeyData("short"));
    }

    @Test
    void keyDataOnNextLineBlocks() {
        var r = new SecurityGate().evaluate(ctx("-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA\n"));
        assertFalse(r.isPassed());
    }

    @Test
    void escapedNewlineAndQuotedBodyCount() {
        String escaped = "key = \"-----BEGIN PRIVATE KEY-----\\nMIIEowIBAAKCAQEA\"";
        int headerEnd = escaped.indexOf("-----BEGIN PRIVATE KEY-----") + "-----BEGIN PRIVATE KEY-----".length();
        assertTrue(SecurityGate.hasKeyBody(new String[]{escaped}, 0, headerEnd));
        String[] quoted = {
                "-----BEGIN PRIVATE KEY-----",
                "",
                "\"MIIEowIBAAKCAQEAaaaaaaaaaaaaaaaaaaaaaaaa\""
        };
        assertTrue(SecurityGate.hasKeyBody(quoted, 0, quoted[0].length()));
    }

    @Test
    void encryptedPemSkipsProcType() {
        String[] lines = {
                "-----BEGIN RSA PRIVATE KEY-----",
                "Proc-Type: 4,ENCRYPTED",
                "DEK-Info: DES-EDE3-CBC,ABC",
                "",
                "MIIEowIBAAKCAQEA"
        };
        assertTrue(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
    }

    @Test
    void opensshAndLongBase64Count() {
        assertTrue(SecurityGate.isKeyData("b3BlbnNzaC1rZXktdjEAAAAA"));
        assertTrue(SecurityGate.isKeyData("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmn"));
        String[] lines = {"-----BEGIN OPENSSH PRIVATE KEY-----", "b3BlbnNzaC1rZXktdjEAAAAAB3NzaC1yc2E"};
        assertTrue(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
    }

    @Test
    void punctuationOnlyFollowingLineIsNotABody() {
        String[] lines = {"-----BEGIN PRIVATE KEY-----", "", "\"", "'", "+", "\\", "not-key-data"};
        assertFalse(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
        var r = new SecurityGate().evaluate(ctx(String.join("\n", lines) + "\n"));
        assertTrue(r.isPassed(), r.getMessage());
    }

    @Test
    void encryptedPemSkipsQuotedBlankAfterHeaders() {
        String[] lines = {
                "-----BEGIN RSA PRIVATE KEY-----",
                "Proc-Type: 4,ENCRYPTED",
                "\"\"",
                "MIIEowIBAAKCAQEA"
        };
        assertTrue(SecurityGate.hasKeyBody(lines, 0, lines[0].length()));
    }
}
