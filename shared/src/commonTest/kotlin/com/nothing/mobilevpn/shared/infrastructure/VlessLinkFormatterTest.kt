package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpXmux
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VlessLinkFormatterTest {
    @Test
    fun roundTrip_preservesUnicodeAndTransportFields() {
        val source = VlessProfile(
            id = "test",
            name = "Мой сервер + Wi-Fi",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            type = VlessTransport.WS,
            security = VlessSecurity.TLS,
            sni = "example.com",
            wsPath = "/vpn?token=a+b&mode=1",
            wsHost = "cdn.example.com",
            alpn = listOf("h2", "http/1.1"),
        )
        val restored = VlessLinkParser.parse(VlessLinkFormatter.format(source))
        assertEquals(source.name, restored.name)
        assertEquals(source.uuid, restored.uuid)
        assertEquals(source.wsPath, restored.wsPath)
        assertEquals(source.alpn, restored.alpn)
    }

    @Test
    fun ipv6Authority_isBracketed() {
        val source = VlessProfile(
            id = "test",
            name = "IPv6",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "2001:db8::1",
            port = 443,
        )
        val link = VlessLinkFormatter.format(source)
        assertTrue(link.contains("@[2001:db8::1]:443"))
        assertEquals(source.host, VlessLinkParser.parse(link).host)
    }

    @Test
    fun roundTrip_xhttpDropsFlowAndKeepsExtra() {
        val source = VlessProfile(
            id = "test",
            name = "xhttp",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            type = VlessTransport.XHTTP,
            security = VlessSecurity.TLS,
            flow = "xtls-rprx-vision",
            xhttpPath = "/xhttp",
            xhttpHost = "cdn.example",
            xhttpMode = XhttpMode.PACKET_UP,
            xhttpExtra = XhttpExtra(
                xPaddingBytes = "100-200",
                xmux = XhttpXmux(maxConcurrency = "8-16"),
            ),
        )
        val restored = VlessLinkParser.parse(VlessLinkFormatter.format(source))
        assertEquals(VlessTransport.XHTTP, restored.type)
        assertEquals(null, restored.flow)
        assertEquals("/xhttp", restored.xhttpPath)
        assertEquals("cdn.example", restored.xhttpHost)
        assertEquals(XhttpMode.PACKET_UP, restored.xhttpMode)
        assertEquals(source.xhttpExtra, restored.xhttpExtra)
    }

    @Test
    fun roundTrip_tcpTlsWsGrpcReality() {
        val uuid = "12345678-1234-4123-8123-123456789abc"
        val tcp = VlessProfile(
            id = "test",
            name = "tcp",
            uuid = uuid,
            host = "example.com",
            port = 443,
            type = VlessTransport.TCP,
            security = VlessSecurity.TLS,
            sni = "example.com",
        )
        val grpc = tcp.copy(name = "grpc", type = VlessTransport.GRPC, grpcServiceName = "svc")
        val reality = tcp.copy(
            name = "reality",
            security = VlessSecurity.REALITY,
            realityPublicKey = "A".repeat(43),
            realityShortId = "ab",
            fingerprint = null,
        )
        listOf(tcp, grpc, reality).forEach { source ->
            val restored = VlessLinkParser.parse(VlessLinkFormatter.format(source))
            assertEquals(source.type, restored.type)
            assertEquals(source.security, restored.security)
            assertEquals(source.sni, restored.sni)
            assertEquals(source.grpcServiceName, restored.grpcServiceName)
            assertEquals(source.fingerprint, restored.fingerprint)
            assertEquals(source.realityPublicKey, restored.realityPublicKey)
        }
        assertTrue(!VlessLinkFormatter.format(reality).contains("fp="))
    }

    @Test
    fun export_buildsFromModel() {
        val source = VlessProfile(
            id = "test",
            name = "n",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            sourceLink = "vless://old",
        )
        assertEquals(VlessLinkFormatter.format(source), VlessLinkFormatter.export(source))
        assertFalse(VlessLinkFormatter.export(source).contains("vless://old"))
    }

    @Test
    fun roundTrip_vmessTrojanShadowsocks() {
        val uuid = "12345678-1234-4123-8123-123456789abc"
        val vmess = VlessProfile(
            id = "test",
            name = "vm",
            uuid = uuid,
            host = "example.com",
            port = 443,
            protocol = ProxyProtocol.VMESS,
            type = VlessTransport.WS,
            security = VlessSecurity.TLS,
            wsPath = "/ws",
            wsHost = "cdn.example",
            vmessSecurity = "auto",
        )
        val trojan = vmess.copy(
            name = "tr",
            protocol = ProxyProtocol.TROJAN,
            password = "hello world",
            uuid = "",
        )
        val shadowsocks = VlessProfile(
            id = "test",
            name = "ss",
            uuid = "",
            host = "example.com",
            port = 8388,
            protocol = ProxyProtocol.SHADOWSOCKS,
            type = VlessTransport.TCP,
            security = VlessSecurity.NONE,
            password = "secret",
            ssMethod = "aes-256-gcm",
        )
        listOf(vmess, trojan, shadowsocks).forEach { source ->
            val restored = ShareLinkParser.parse(VlessLinkFormatter.format(source))
            assertEquals(source.protocol, restored.protocol)
            assertEquals(source.host, restored.host)
            assertEquals(source.port, restored.port)
            assertEquals(source.type, restored.type)
            assertEquals(source.password, restored.password)
            assertEquals(source.ssMethod, restored.ssMethod)
            assertEquals(source.wsPath, restored.wsPath)
        }
    }
}
