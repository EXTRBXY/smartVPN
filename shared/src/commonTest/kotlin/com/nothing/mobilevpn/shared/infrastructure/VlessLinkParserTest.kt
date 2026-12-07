package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnException
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpXmux
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.ByteString.Companion.encodeUtf8

class VlessLinkParserTest {
    @Test
    fun parse_minimalTlsTcp() {
        val link =
            "vless://12345678-1234-4123-8123-123456789abc@example.com:443?encryption=none&security=tls&type=tcp#Test"
        val p = VlessLinkParser.parse(link)
        assertEquals("example.com", p.host)
        assertEquals(443, p.port)
        assertEquals("12345678-1234-4123-8123-123456789abc", p.uuid)
        assertEquals(VlessTransport.TCP, p.type)
        assertEquals(VlessSecurity.TLS, p.security)
        assertEquals("Test", p.name)
        // id получен прежним алгоритмом, когда type/security были строками: переход на enum
        // не должен менять id, иначе повторный импорт создаст дубликат профиля.
        assertEquals("818942c831d3a2a0", p.id)
        val reordered = "  vless://12345678-1234-4123-8123-123456789abc@example.com:443" +
            "?type=tcp&encryption=%20none%20&security=tls#Test"
        assertEquals(p.id, VlessLinkParser.parse(reordered).id)
    }

    @Test
    fun parse_reality() {
        val link =
            "vless://12345678-1234-4123-8123-123456789abc@example.com:443" +
                "?type=tcp&security=reality&encryption=none&pbk=aaa&sid=bbb&sni=real.example#r"
        val p = VlessLinkParser.parse(link)
        assertEquals(VlessSecurity.REALITY, p.security)
        assertEquals("aaa", p.realityPublicKey)
        assertEquals("bbb", p.realityShortId)
        assertEquals("real.example", p.sni)
    }

    @Test
    fun rejects_non_vless() {
        val e = assertFailsWith<VpnException> {
            ShareLinkParser.parse("https://example.com")
        }
        assertEquals(VpnError.LinkNotVless, e.error)
    }

    @Test
    fun rejects_bad_encryption() {
        val e = assertFailsWith<VpnException> {
            VlessLinkParser.parse(
                "vless://12345678-1234-4123-8123-123456789abc@h:1?encryption=aes128&type=tcp&security=tls",
            )
        }
        assertEquals(VpnError.LinkUnsupported, e.error)
    }

    @Test
    fun parse_xhttp_andLegacySplithttp() {
        val link =
            "vless://12345678-1234-4123-8123-123456789abc@example.com:443" +
                "?type=xhttp&security=reality&encryption=none&pbk=aaa&sid=bbb&sni=real.example" +
                "&path=%2Fxhttp&host=cdn.example&mode=stream-up&flow=xtls-rprx-vision" +
                "&extra=%7B%22xPaddingBytes%22%3A%22100-200%22%2C%22noGRPCHeader%22%3Atrue%7D#x"
        val parsed = VlessLinkParser.parse(link)
        assertEquals(VlessTransport.XHTTP, parsed.type)
        assertEquals("/xhttp", parsed.xhttpPath)
        assertEquals("cdn.example", parsed.xhttpHost)
        assertEquals(XhttpMode.STREAM_UP, parsed.xhttpMode)
        assertEquals(null, parsed.flow)
        assertEquals(null, parsed.wsPath)
        assertEquals(XhttpExtra(xPaddingBytes = "100-200", noGRPCHeader = true), parsed.xhttpExtra)

        val legacy = VlessLinkParser.parse(
            "vless://12345678-1234-4123-8123-123456789abc@example.com:443?type=splithttp&security=tls&encryption=none",
        )
        assertEquals(VlessTransport.XHTTP, legacy.type)
        assertEquals(XhttpMode.AUTO, legacy.xhttpMode)
    }

    @Test
    fun parse_xhttpLinkIdStaysPut() {
        val link = "vless://12345678-1234-4123-8123-123456789abc@example.com:443?type=xhttp&security=tls&encryption=none#x"
        val reordered = "vless://12345678-1234-4123-8123-123456789abc@example.com:443?encryption=%20none%20&security=tls&type=xhttp#x"
        val first = VlessLinkParser.parse(link)
        val second = VlessLinkParser.parse(reordered)
        assertEquals("906f21c309851f56", first.id)
        assertEquals(first.id, second.id)
    }

    @Test
    fun parse_xhttp_queryWinsAndKeepsUnknown() {
        val mode = VlessLinkParser.parse(
            "vless://12345678-1234-4123-8123-123456789abc@h:1?type=xhttp&security=tls" +
                "&mode=auto&extra=%7B%22mode%22%3A%22packet-up%22%7D",
        )
        assertEquals(XhttpMode.AUTO, mode.xhttpMode)
        assertTrue(mode.conflicts.contains("mode"))

        val emptyDownload = VlessLinkParser.parse(
            "vless://12345678-1234-4123-8123-123456789abc@h:1?type=xhttp&security=tls" +
                "&extra=%7B%22downloadSettings%22%3A%7B%7D%7D",
        )
        assertNull(emptyDownload.xhttpExtra?.download)

        val download = VlessLinkParser.parse(
            "vless://12345678-1234-4123-8123-123456789abc@example.com:443?type=xhttp&security=tls" +
                "&extra=" + LinkCodec.encode("""{"downloadSettings":{"address":"dl.example","port":8443}}"""),
        )
        assertEquals("dl.example", download.xhttpExtra?.download?.server)
        assertEquals(8443, download.xhttpExtra?.download?.serverPort)
    }

    @Test
    fun parse_xhttp_xmuxBlankAndZero() {
        val blank = VlessLinkParser.parse(
            xhttpExtra("""{"xmux":{"maxConcurrency":"","maxConnections":"2"}}"""),
        )
        assertEquals(XhttpXmux(maxConnections = "2"), blank.xhttpExtra?.xmux)

        val zero = VlessLinkParser.parse(
            xhttpExtra("""{"xmux":{"maxConcurrency":"0","maxConnections":"2"}}"""),
        )
        assertEquals(XhttpXmux(maxConcurrency = "0", maxConnections = "2"), zero.xhttpExtra?.xmux)
    }

    @Test
    fun parse_xhttp_paddingQueryOverridesExtra() {
        val same = VlessLinkParser.parse(
            xhttpExtra("""{"mode":"packet-up","xPaddingBytes":"100-200"}""") + "&mode=packet-up&x_padding_bytes=100-200",
        )
        assertEquals(XhttpMode.PACKET_UP, same.xhttpMode)
        assertEquals("100-200", same.xhttpExtra?.xPaddingBytes)
        assertTrue("mode" !in same.conflicts)
        assertTrue("xPaddingBytes" !in same.conflicts)

        val overridden = VlessLinkParser.parse(
            xhttpExtra("""{"xPaddingBytes":"100-1000"}""") + "&x_padding_bytes=50-80",
        )
        assertEquals("50-80", overridden.xhttpExtra?.xPaddingBytes)
        assertTrue(overridden.conflicts.contains("xPaddingBytes"))
    }

    @Test
    fun parse_xhttp_unknownKeySurvivesRebuild() {
        val parsed = VlessLinkParser.parse(xhttpExtra("""{"mystery":"keep"}"""))
        assertTrue(parsed.retained.any { it.path == "extra.mystery" })
        val rebuilt = VlessLinkFormatter.format(parsed.copy(sourceLink = null))
        val again = VlessLinkParser.parse(rebuilt)
        assertTrue(again.retained.any { it.path == "extra.mystery" })
    }

    @Test
    fun parse_vmessAndTrojanShareTransport() {
        val vmessJson = """{"ps":"vm","add":"example.com","port":"443","id":"12345678-1234-4123-8123-123456789abc","net":"ws","tls":"tls","path":"/ws","host":"cdn.example"}"""
        val vmess = ShareLinkParser.parse("vmess://${vmessJson.encodeUtf8().base64()}")
        assertEquals(ProxyProtocol.VMESS, vmess.protocol)
        assertEquals(VlessTransport.WS, vmess.type)
        assertEquals("/ws", vmess.wsPath)
        assertEquals("cdn.example", vmess.wsHost)
        val shuffled = """{"host":" cdn.example ","path":"/ws","tls":"tls","net":"ws","id":"12345678-1234-4123-8123-123456789abc","port":"443","add":"example.com","ps":"vm","scy":"aes-128-gcm","aid":"4"}"""
        val again = ShareLinkParser.parse("vmess://${shuffled.encodeUtf8().base64()}")
        assertEquals(vmess.id, again.id)
        assertEquals("aes-128-gcm", again.vmessSecurity)
        assertEquals(4, again.alterId)

        val trojan = ShareLinkParser.parse(
            "trojan://secret@example.com:443?type=ws&security=tls&path=%2Fws&host=cdn.example#t",
        )
        assertEquals(ProxyProtocol.TROJAN, trojan.protocol)
        assertEquals(VlessTransport.WS, trojan.type)
        assertEquals("/ws", trojan.wsPath)
        assertEquals("secret", trojan.password)

        val encodedPassword = ShareLinkParser.parse(
            "trojan://hello%20world@example.com:443?type=tcp&security=tls#t",
        )
        assertEquals("hello world", encodedPassword.password)
    }

    @Test
    fun parse_shadowsocksSip002AndLegacy() {
        val user = "aes-256-gcm:secret".encodeUtf8().base64().trimEnd('=')
        val sip = ShareLinkParser.parse("ss://$user@example.com:443#s")
        assertEquals(ProxyProtocol.SHADOWSOCKS, sip.protocol)
        assertEquals("aes-256-gcm", sip.ssMethod)
        assertEquals("secret", sip.password)
        assertEquals("example.com", sip.host)
        assertEquals(443, sip.port)

        val legacy = "aes-256-gcm:secret@example.com:8443".encodeUtf8().base64()
        val old = ShareLinkParser.parse("ss://$legacy")
        assertEquals("aes-256-gcm", old.ssMethod)
        assertEquals("secret", old.password)
        assertEquals(8443, old.port)
    }

    @Test
    fun parse_xhttp_paddingObjectBecomesRange() {
        val ranged = VlessLinkParser.parse(xhttpExtra("""{"xPaddingBytes":{"from":100,"to":200}}"""))
        assertEquals("100-200", ranged.xhttpExtra?.xPaddingBytes)
        val equal = VlessLinkParser.parse(xhttpExtra("""{"xPaddingBytes":{"from":100,"to":100}}"""))
        assertEquals("100", equal.xhttpExtra?.xPaddingBytes)
    }

    @Test
    fun deferredScheme_isNotAProfile() {
        val error = assertFailsWith<VpnException> { ShareLinkParser.parse("hysteria2://example.com:443") }
        assertEquals(VpnError.LinkSchemeDeferred, error.error)
        assertTrue(ShareLinkParser.isDeferred("tuic://example.com:443"))
    }

    @Test
    fun grpcMode_staysInExtraQuery() {
        val parsed = VlessLinkParser.parse(
            "vless://12345678-1234-4123-8123-123456789abc@example.com:443?type=grpc&security=tls&mode=gun&serviceName=svc",
        )
        assertEquals(VlessTransport.GRPC, parsed.type)
        assertEquals("gun", parsed.extraQuery["mode"])
        assertEquals("svc", parsed.grpcServiceName)
    }

    private fun xhttpExtra(json: String): String =
        "vless://12345678-1234-4123-8123-123456789abc@example.com:443?type=xhttp&security=tls&extra=" +
            LinkCodec.encode(json)
}
