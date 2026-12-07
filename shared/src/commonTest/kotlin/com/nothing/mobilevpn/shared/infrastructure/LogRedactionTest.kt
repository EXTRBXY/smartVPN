package com.nothing.mobilecore.shared.infrastructure

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogRedactionTest {
    @Test
    fun redactForLog_hidesSessionPathWindows() {
        val source = "failed to open C:\\data\\user\\0\\pkg\\no_backup\\sing-box-session-123.json"
        val redacted = LogRedaction.redactForLog(source)
        assertFalse(redacted.contains("sing-box-session-123.json"))
        assertTrue(redacted.contains("[path]"))
    }

    @Test
    fun redactForLog_hidesSessionPathUnix() {
        val source = "failed to open /data/user/0/pkg/no_backup/sing-box-session-123.json"
        val redacted = LogRedaction.redactForLog(source)
        assertFalse(redacted.contains("sing-box-session-123.json"))
        assertTrue(redacted.contains("[path]"))
    }

    @Test
    fun redactForLog_hidesShareSecrets() {
        val source = "trojan://secret@example.com:443 ss://Y2hhY2hhMjAtaWV0Zi1wb2x5MTMwNTpwYXNz@example.com:443 " +
            "vmess://eyJhZGQiOiJleGFtcGxlLmNvbSJ9 ?encryption=mlkem768x25519plus.native.0rtt.aaaa&ech=config"
        val redacted = LogRedaction.redactForLog(source)
        assertFalse(redacted.contains("secret@"))
        assertFalse(redacted.contains("Y2hhY2hh"))
        assertFalse(redacted.contains("eyJhZGQi"))
        assertFalse(redacted.contains("mlkem"))
        assertFalse(redacted.contains("ech=config"))
    }
}
