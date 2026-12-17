package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.application.SubscriptionListParser
import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnException
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubscriptionListParserTest {
    private val uuid = "12345678-1234-4123-8123-123456789abc"
    private val vless = "vless://$uuid@example.test:443?security=tls&type=xhttp&path=%2Fxhttp&custom=kept#VLESS"
    private val realityKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    private val vmess = "vmess://" +
        """{"ps":"V","add":"example.test","port":"443","id":"$uuid","net":"ws","tls":"tls","path":"/ws"}"""
            .encodeUtf8().base64()
    private val ss = "ss://${"aes-256-gcm:synthetic".encodeUtf8().base64().trimEnd('=')}@example.test:8388#SS"
    private val trojan = "trojan://synthetic@example.test:443?security=tls#Trojan"

    @Test
    fun plainAndFoldedBase64YieldTheSameMixedList() {
        val raw = listOf(
            "\uFEFF# comment", "", vless, vmess, trojan, ss, "hysteria2://example.test:443", vless,
        ).joinToString("\r\n")
        val encoded = "\uFEFF" + raw.encodeUtf8().base64Url().trimEnd('=').chunked(50).joinToString("\r\n")
        val plain = SubscriptionListParser.parse(raw.encodeToByteArray())
        assertEquals(plain, SubscriptionListParser.parse(encoded.encodeToByteArray()))
        assertEquals(plain, SubscriptionListParser.parse(raw.encodeUtf8().base64().encodeToByteArray()))
        assertEquals(listOf(ProxyProtocol.VLESS, ProxyProtocol.VMESS, ProxyProtocol.TROJAN, ProxyProtocol.SHADOWSOCKS),
            plain.profiles.map { it.protocol })
        assertEquals(2, plain.skipped)
        assertFalse(plain.damaged)
        assertEquals(VlessTransport.XHTTP, plain.profiles[0].type)
        assertEquals("/xhttp", plain.profiles[0].xhttpPath)
        assertEquals("kept", plain.profiles[0].extraQuery["custom"])
    }

    @Test
    fun credentialsDistinguishNodesWhileRenamingDoesNot() {
        val reality = "vless://$uuid@example.test:443?security=reality&type=xhttp&path=%2Fx&pbk=$realityKey&sid=aa"
        val links = listOf(trojan, trojan.replace("synthetic", "other"), reality, reality.replace("sid=aa", "sid=ff"))
        val result = SubscriptionListParser.parse(links.joinToString("\n").encodeToByteArray())
        assertEquals(4, result.profiles.map { it.id }.toSet().size)
        assertEquals(realityKey, result.profiles[2].realityPublicKey)
        assertEquals(result.profiles[0].id,
            SubscriptionListParser.parse(trojan.replace("#Trojan", "#Renamed").encodeToByteArray()).profiles.single().id)
    }

    @Test
    fun damagedSupportedLinksAreFlaggedAndStructuredBodiesRejected() {
        val parsed = SubscriptionListParser.parse("$vless\nvless://invalid\nunknown://host".encodeToByteArray())
        assertTrue(parsed.damaged)
        assertEquals(2, parsed.skipped)
        val unusable = listOf(
            "", "<html>\n$vless\n</html>", "{\n$vless\n}", "---\n$vless", "hysteria2://example.test",
            "# comment\nproxies:\n$vless",
            "vless://broken", "not a subscription", vless.encodeUtf8().base64().encodeUtf8().base64(),
        )
        for (body in unusable) assertError(VpnError.SubscriptionContent, body.encodeToByteArray())
        assertError(VpnError.SubscriptionContent, byteArrayOf(0xC3.toByte(), 0x28))
    }

    @Test
    fun responseLineAndEntryLimitsRejectTheEntireResponse() {
        assertError(VpnError.SubscriptionLimit, ByteArray(SubscriptionListParser.MAX_BODY_BYTES + 1))
        assertError(VpnError.SubscriptionLimit, "$vless\n${" ".repeat(SubscriptionListParser.MAX_LINE_BYTES + 1)}".encodeToByteArray())
        val atLimit = List(SubscriptionListParser.MAX_NODES) { vless }
        assertEquals(1, SubscriptionListParser.parse(atLimit.joinToString("\n").encodeToByteArray()).profiles.size)
        assertError(VpnError.SubscriptionLimit, (atLimit + "unknown://host").joinToString("\n").encodeToByteArray())
    }

    @Test
    fun metadataAcceptsCaseInsensitiveNamesAndIgnoresInvalidValues() {
        val title = "Panel\u202E name".encodeUtf8().base64()
        val metadata = SubscriptionHeaders.parse("example.test", mapOf(
            "pROFile-TItle" to "base64:$title",
            "PROFILE-UPDATE-INTERVAL" to "3",
            "Subscription-Userinfo" to "UPLOAD=1; download=9223372036854775808; total=0; expire=0; url=https://example.test",
        ))
        assertEquals("Panel name", metadata.title)
        assertEquals(3L, metadata.intervalHours)
        assertEquals(1L, metadata.uploadBytes)
        assertNull(metadata.downloadBytes)
        assertEquals(0L, metadata.totalBytes)
        assertEquals(0L, metadata.expiresAtSeconds)
        for (interval in listOf("-1", "0", "bogus", Long.MAX_VALUE.toString())) {
            val invalid = SubscriptionHeaders.parse("example.test", mapOf(
                "Profile-Title" to "base64:invalid!",
                "Profile-Update-Interval" to interval,
                "Subscription-Userinfo" to "expire=${Long.MAX_VALUE};total=-1",
            ))
            assertEquals(SubscriptionMetadata(title = "example.test"), invalid)
        }
    }

    private fun assertError(expected: VpnError, body: ByteArray) {
        assertEquals(expected, assertFailsWith<VpnException> { SubscriptionListParser.parse(body) }.error)
    }
}
