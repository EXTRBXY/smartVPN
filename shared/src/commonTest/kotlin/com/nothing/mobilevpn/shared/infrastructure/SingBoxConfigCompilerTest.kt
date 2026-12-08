package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.DnsMode
import com.nothing.mobilecore.shared.domain.MultiplexOptions
import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.TlsExtras
import com.nothing.mobilecore.shared.domain.TransportExtras
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpXmux
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingBoxConfigCompilerTest {
    private val profile = VlessProfile(
        id = "abc",
        name = "n",
        uuid = "12345678-1234-4123-8123-123456789abc",
        host = "example.com",
        port = 443,
        type = VlessTransport.TCP,
        security = VlessSecurity.TLS,
        sni = "example.com",
    )
    private val policy = TunnelPolicy(
        tunIpv4Cidr = "198.18.0.1/30",
        mtu = 1500,
        dnsMode = DnsMode.SYSTEM,
    )

    @Test
    fun compile_containsCoreKeys() {
        val json = SingBoxConfigCompiler().compile(profile, policy).getOrThrow()
        assertTrue(json.contains("\"type\":\"tun\"") || json.contains("\"type\": \"tun\""))
        assertTrue(json.contains("\"type\":\"vless\"") || json.contains("\"type\": \"vless\""))
        assertTrue(json.contains("198.18.0.1/30"))
        assertTrue(json.contains("hijack-dns"))
        assertTrue(json.contains("\"tag\":\"proxy-node\"") || json.contains("\"tag\": \"proxy-node\""))
        assertTrue(json.contains("\"type\":\"selector\"") || json.contains("\"type\": \"selector\""))
    }

    @Test
    fun compile_failsForRealityWithoutKeys() {
        val realityProfile = profile.copy(security = VlessSecurity.REALITY, realityPublicKey = null, realityShortId = null)
        val result = SingBoxConfigCompiler().compile(realityProfile, policy)
        assertFalse(result.isSuccess)
    }

    @Test
    fun compile_failsWhenProfileSecretMissing() {
        val invalid = profile.copy(uuid = "")
        val result = SingBoxConfigCompiler().compile(invalid, policy)
        assertFalse(result.isSuccess)
    }

    @Test
    fun compile_includesDohResolverForDohPolicy() {
        val dohPolicy = policy.copy(
            dnsMode = DnsMode.DOH,
            dohServer = "dns.google",
            dohPath = "/dns-query",
            dohSni = "dns.google",
        )
        val json = SingBoxConfigCompiler().compile(profile, dohPolicy).getOrThrow()
        assertTrue(json.contains("\"type\":\"https\"") || json.contains("\"type\": \"https\""))
        assertTrue(json.contains("dns.google"))
        assertTrue(json.contains("\"domain_resolver\":\"local\"") || json.contains("\"domain_resolver\": \"local\""))
        assertFalse(json.contains("\"detour\":\"direct\"") || json.contains("\"detour\": \"direct\""))
    }

    @Test
    fun compile_usesLocalDnsForSystemPolicy() {
        val systemPolicy = policy.copy(dnsMode = DnsMode.SYSTEM)
        val json = SingBoxConfigCompiler().compile(profile, systemPolicy).getOrThrow()
        assertTrue(json.contains("\"tag\":\"local\"") || json.contains("\"tag\": \"local\""))
        assertFalse(json.contains("\"detour\":\"direct\""))
    }

    @Test
    fun compile_dohByIpDoesNotRequireDomainResolver() {
        val dohPolicy = policy.copy(
            dnsMode = DnsMode.DOH,
            dohServer = "1.1.1.1",
            dohPath = "/dns-query",
            dohSni = "cloudflare-dns.com",
        )
        val json = SingBoxConfigCompiler().compile(profile, dohPolicy).getOrThrow()
        assertFalse(json.contains("\"domain_resolver\":\"local\"") || json.contains("\"domain_resolver\": \"local\""))
        assertTrue(json.contains("\"tag\":\"local\"") || json.contains("\"tag\": \"local\""))
    }

    @Test
    fun compile_routesLocalDomainsAndSelectedAppsToSystemDns() {
        val splitDns = policy.copy(
            dnsMode = DnsMode.DOH,
            localDnsDomains = listOf("lan", "corp.example"),
            systemDnsPackageNames = listOf("com.example.app"),
        )
        val json = SingBoxConfigCompiler().compile(profile, splitDns).getOrThrow()
        assertTrue(json.contains("\"domain_suffix\":[\"lan\",\"corp.example\"]"))
        assertTrue(json.contains("\"package_name\":[\"com.example.app\"]"))
        assertTrue(json.contains("\"server\":\"local\""))
        assertTrue(json.contains("\"final\":\"doh\""))
        assertTrue(json.contains("hijack-dns"))
    }

    @Test
    fun compile_hasNoLegacySpecialOutbounds() {
        // block/dns outbounds устарели в sing-box 1.11 и удалены в 1.13 (ядро сейчас 1.14).
        val json = SingBoxConfigCompiler().compile(profile, policy).getOrThrow()
        val types = Json.parseToJsonElement(json).jsonObject["outbounds"]!!.jsonArray
            .map { it.jsonObject["type"]!!.jsonPrimitive.content }
        assertEquals(listOf("vless", "selector", "direct"), types)
    }

    @Test
    fun compile_xhttpTransportUsesSingBoxFieldNames() {
        val xhttp = profile.copy(
            type = VlessTransport.XHTTP,
            flow = "xtls-rprx-vision",
            xhttpPath = "/xhttp",
            xhttpHost = "cdn.example",
            xhttpMode = XhttpMode.STREAM_ONE,
            xhttpExtra = XhttpExtra(
                xPaddingBytes = "100-200",
                noGRPCHeader = true,
                xmux = XhttpXmux(maxConcurrency = "8-16"),
            ),
        )
        val json = Json.parseToJsonElement(SingBoxConfigCompiler().compile(xhttp, policy).getOrThrow())
        val outbound = json.jsonObject["outbounds"]!!.jsonArray.first().jsonObject
        assertEquals(null, outbound["flow"])
        val transport = outbound["transport"]!!.jsonObject
        assertEquals("xhttp", transport["type"]!!.jsonPrimitive.content)
        assertEquals("stream-one", transport["mode"]!!.jsonPrimitive.content)
        assertEquals("/xhttp", transport["path"]!!.jsonPrimitive.content)
        assertEquals("cdn.example", transport["host"]!!.jsonPrimitive.content)
        assertEquals("100-200", transport["x_padding_bytes"]!!.jsonPrimitive.content)
        assertEquals(true, transport["no_grpc_header"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("8-16", transport["xmux"]!!.jsonObject["max_concurrency"]!!.jsonPrimitive.content)
    }

    @Test
    fun compile_realityWithoutFingerprintEnablesUtls() {
        val reality = profile.copy(
            security = VlessSecurity.REALITY,
            fingerprint = null,
            realityPublicKey = "A".repeat(43),
            realityShortId = null,
        )
        val json = SingBoxConfigCompiler().compile(reality, policy).getOrThrow()
        val tls = Json.parseToJsonElement(json).jsonObject["outbounds"]!!.jsonArray.first().jsonObject["tls"]!!.jsonObject
        val utls = tls["utls"]!!.jsonObject
        assertEquals(true, utls["enabled"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(null, utls["fingerprint"])
        assertEquals(null, tls["reality"]!!.jsonObject["short_id"])
    }

    @Test
    fun compile_writesDownloadMuxTlsAndTransports() {
        val compiler = SingBoxConfigCompiler()
        val download = profile.copy(
            type = VlessTransport.XHTTP,
            xhttpMode = XhttpMode.AUTO,
            xhttpExtra = XhttpExtra(
                download = XhttpDownload(
                    server = "dl.example",
                    serverPort = 8443,
                    security = VlessSecurity.REALITY,
                    sni = "dl.example",
                    realityPublicKey = "A".repeat(43),
                    fingerprint = null,
                ),
            ),
        )
        val downloadJson = outbound(compiler.compile(download, policy).getOrThrow())["transport"]!!
            .jsonObject["download"]!!.jsonObject
        assertEquals("100-1000", downloadJson["x_padding_bytes"]!!.jsonPrimitive.content)
        assertEquals("dl.example", downloadJson["server"]!!.jsonPrimitive.content)
        assertEquals(8443, downloadJson["server_port"]!!.jsonPrimitive.content.toInt())
        val downloadTls = downloadJson["tls"]!!.jsonObject
        assertEquals(true, downloadTls["utls"]!!.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(null, downloadTls["utls"]!!.jsonObject["fingerprint"])
        assertEquals("A".repeat(43), downloadTls["reality"]!!.jsonObject["public_key"]!!.jsonPrimitive.content)

        val mux = outbound(compiler.compile(profile.copy(multiplex = MultiplexOptions(enabled = true, protocol = "h2mux")), policy).getOrThrow())
        assertEquals(true, mux["multiplex"]!!.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("h2mux", mux["multiplex"]!!.jsonObject["protocol"]!!.jsonPrimitive.content)

        val tls = outbound(
            compiler.compile(profile.copy(tlsExtras = TlsExtras(insecure = true, minVersion = "1.2")), policy).getOrThrow(),
        )["tls"]!!.jsonObject
        assertEquals(true, tls["insecure"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("1.2", tls["min_version"]!!.jsonPrimitive.content)

        val kcp = outbound(
            compiler.compile(
                profile.copy(type = VlessTransport.KCP, transportExtras = TransportExtras(kcpMtu = 1350, kcpHeader = "none")),
                policy,
            ).getOrThrow(),
        )["transport"]!!.jsonObject
        assertEquals("mkcp", kcp["type"]!!.jsonPrimitive.content)
        assertEquals(1350, kcp["mtu"]!!.jsonPrimitive.content.toInt())

        val http = outbound(
            compiler.compile(
                profile.copy(type = VlessTransport.HTTP, transportExtras = TransportExtras(httpMethod = "GET")),
                policy,
            ).getOrThrow(),
        )["transport"]!!.jsonObject
        assertEquals("http", http["type"]!!.jsonPrimitive.content)
        assertEquals("GET", http["method"]!!.jsonPrimitive.content)

        val grpc = outbound(
            compiler.compile(profile.copy(type = VlessTransport.GRPC, grpcServiceName = "svc"), policy).getOrThrow(),
        )["transport"]!!.jsonObject
        assertEquals("grpc", grpc["type"]!!.jsonPrimitive.content)
        assertEquals("svc", grpc["service_name"]!!.jsonPrimitive.content)
    }

    @Test
    fun compile_writesVmessTlsExtrasAndEarlyData() {
        val compiler = SingBoxConfigCompiler()
        val vmess = outbound(
            compiler.compile(
                profile.copy(
                    protocol = ProxyProtocol.VMESS,
                    vmessSecurity = "aes-128-gcm",
                    alterId = 2,
                    globalPadding = true,
                ),
                policy,
            ).getOrThrow(),
        )
        assertEquals("aes-128-gcm", vmess["security"]!!.jsonPrimitive.content)
        assertEquals(2, vmess["alter_id"]!!.jsonPrimitive.content.toInt())
        assertEquals(true, vmess["global_padding"]!!.jsonPrimitive.content.toBoolean())

        val tls = outbound(
            compiler.compile(
                profile.copy(
                    alpn = listOf("h2"),
                    tlsExtras = TlsExtras(
                        maxVersion = "1.3",
                        cipherSuites = listOf("TLS_AES_128_GCM_SHA256"),
                        curvePreferences = listOf("X25519"),
                        echConfig = listOf("-----BEGIN ECH CONFIGS-----\nQUJD\n-----END ECH CONFIGS-----"),
                    ),
                ),
                policy,
            ).getOrThrow(),
        )["tls"]!!.jsonObject
        assertEquals("h2", tls["alpn"]!!.jsonArray.first().jsonPrimitive.content)
        assertEquals("1.3", tls["max_version"]!!.jsonPrimitive.content)
        assertEquals("TLS_AES_128_GCM_SHA256", tls["cipher_suites"]!!.jsonArray.first().jsonPrimitive.content)
        assertEquals("X25519", tls["curve_preferences"]!!.jsonArray.first().jsonPrimitive.content)
        assertNull(tls["ech"])

        val ws = outbound(
            compiler.compile(
                profile.copy(
                    type = VlessTransport.WS,
                    wsPath = "/ws",
                    transportExtras = TransportExtras(wsEarlyData = 256, wsEarlyDataHeader = "Early-Data"),
                ),
                policy,
            ).getOrThrow(),
        )["transport"]!!.jsonObject
        assertEquals(256, ws["max_early_data"]!!.jsonPrimitive.content.toInt())
        assertEquals("Early-Data", ws["early_data_header_name"]!!.jsonPrimitive.content)
    }

    @Test
    fun compile_emptyBypass_keepsHijackOnlyRoute() {
        val withLocalDns = policy.copy(
            dnsMode = DnsMode.DOH,
            dohServer = "1.1.1.1",
            dohPath = "/dns-query",
            dohSni = "cloudflare-dns.com",
            localDnsDomains = listOf("lan"),
        )
        val root = compiled(withLocalDns)
        val route = root["route"]!!.jsonObject
        assertEquals("proxy", route["final"]!!.jsonPrimitive.content)
        assertEquals(true, route["auto_detect_interface"]!!.jsonPrimitive.boolean)
        val rules = route["rules"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("hijack-dns"), rules.map { it["action"]!!.jsonPrimitive.content })
        assertTrue(rules.none { it.containsKey("domain_suffix") })
        assertEquals(listOf("lan"), dnsDomainSuffixes(root))
    }

    @Test
    fun compile_bypassDomains_sniffThenHijackThenDirect() {
        val root = compiled(
            policy.copy(bypassDomains = listOf("*.Example.com", ".example.com", "", "example.com")),
        )
        val route = root["route"]!!.jsonObject
        assertEquals("proxy", route["final"]!!.jsonPrimitive.content)
        assertEquals(true, route["auto_detect_interface"]!!.jsonPrimitive.boolean)
        val rules = route["rules"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("sniff", "hijack-dns", "route"), rules.map { it["action"]!!.jsonPrimitive.content })
        assertEquals(setOf("action"), rules[0].keys)
        assertEquals(listOf(53), rules[1]["port"]!!.jsonArray.map { it.jsonPrimitive.content.toInt() })
        assertEquals(listOf("Example.com", "example.com"), stringList(rules[2]["domain_suffix"]!!))
        assertEquals("direct", rules[2]["outbound"]!!.jsonPrimitive.content)
        assertTrue(rules.none { it["action"]!!.jsonPrimitive.content == "bypass" })
        assertEquals(
            listOf("vless", "selector", "direct"),
            root["outbounds"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content },
        )
        assertNull(root["dns"]!!.jsonObject["rules"])
    }

    @Test
    fun compile_dohMergesBypassSuffixesIntoLocalDnsRule() {
        val withLocals = compiled(
            policy.copy(
                dnsMode = DnsMode.DOH,
                dohServer = "1.1.1.1",
                dohPath = "/dns-query",
                dohSni = "cloudflare-dns.com",
                localDnsDomains = listOf(".lan", "Example.com"),
                bypassDomains = listOf("Example.com", "example.com", "direct.test"),
                systemDnsPackageNames = listOf("com.example.app"),
            ),
        )
        val dnsRules = withLocals["dns"]!!.jsonObject["rules"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("lan", "Example.com", "example.com", "direct.test"), dnsDomainSuffixes(withLocals))
        assertEquals("local", dnsRules[0]["server"]!!.jsonPrimitive.content)
        assertEquals("route", dnsRules[0]["action"]!!.jsonPrimitive.content)
        assertEquals(1, dnsRules.count { it.containsKey("domain_suffix") })
        assertEquals(listOf("com.example.app"), stringList(dnsRules[1]["package_name"]!!))
        assertEquals(listOf("Example.com", "example.com", "direct.test"), routeDomainSuffixes(withLocals))

        val bypassOnly = compiled(
            policy.copy(
                dnsMode = DnsMode.DOH,
                dohServer = "dns.google",
                dohPath = "/dns-query",
                dohSni = "dns.google",
                bypassDomains = listOf("direct.test"),
            ),
        )
        assertEquals(listOf("direct.test"), dnsDomainSuffixes(bypassOnly))
        assertEquals("local", bypassOnly["dns"]!!.jsonObject["rules"]!!.jsonArray.first().jsonObject["server"]!!.jsonPrimitive.content)
    }

    @Test
    fun compile_systemDns_hasRouteRuleWithoutDnsRule() {
        val root = compiled(
            policy.copy(
                dnsMode = DnsMode.SYSTEM,
                bypassDomains = listOf("direct.test"),
                systemDnsPackageNames = listOf("com.example.app"),
            ),
        )
        assertNull(root["dns"]!!.jsonObject["rules"])
        assertEquals("local", root["dns"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        assertEquals(listOf("direct.test"), routeDomainSuffixes(root))
        val actions = root["route"]!!.jsonObject["rules"]!!.jsonArray.map { it.jsonObject["action"]!!.jsonPrimitive.content }
        assertEquals(listOf("sniff", "hijack-dns", "route"), actions)
    }

    @Test
    fun compile_linkEchIsNotWrittenNextToUtls() {
        val b64 = "dGVzdA=="
        val tls = outbound(
            SingBoxConfigCompiler().compile(
                profile.copy(
                    fingerprint = "chrome",
                    alpn = listOf("http/1.1"),
                    tlsExtras = TlsExtras(echConfig = listOf(b64)),
                ),
                policy,
            ).getOrThrow(),
        )["tls"]!!.jsonObject
        assertNull(tls["ech"])
        assertEquals("chrome", tls["utls"]!!.jsonObject["fingerprint"]!!.jsonPrimitive.content)
        assertEquals(listOf("http/1.1"), tls["alpn"]!!.jsonArray.map { it.jsonPrimitive.content })

        assertNull(tlsOf(listOf("ech-name.example+https://dns.example/dns-query"))["ech"])
        assertNull(tlsOf(listOf("https://dns.example/dns-query"))["ech"])
        assertNull(tlsOf(listOf("example-ech"))["ech"])
        assertNull(tlsOf(listOf("-----BEGIN ECH CONFIGS-----\nQUJD\n-----END ECH CONFIGS-----"))["ech"])
    }

    @Test
    fun compile_parsedVlessEchStaysOutOfJsonAndInExport() {
        val b64 = "dGVzdA=="
        val link = "vless://12345678-1234-4123-8123-123456789abc@ech.example:443" +
            "?encryption=none&security=tls&type=tcp&fp=chrome&ech=$b64"
        val parsed = VlessLinkParser.parse(link)
        assertEquals(listOf(b64), parsed.tlsExtras.echConfig)
        val tls = outbound(SingBoxConfigCompiler().compile(parsed, policy).getOrThrow())["tls"]!!.jsonObject
        assertNull(tls["ech"])
        assertEquals("chrome", tls["utls"]!!.jsonObject["fingerprint"]!!.jsonPrimitive.content)
        val exported = VlessLinkFormatter.format(parsed)
        assertEquals(listOf(b64), VlessLinkParser.parse(exported).tlsExtras.echConfig)
    }

    private fun tlsOf(stored: List<String>, source: VlessProfile = profile) = outbound(
        SingBoxConfigCompiler().compile(
            source.copy(security = VlessSecurity.TLS, tlsExtras = source.tlsExtras.copy(echConfig = stored)),
            policy,
        ).getOrThrow(),
    )["tls"]!!.jsonObject

    private fun compiled(tunnelPolicy: TunnelPolicy) =
        Json.parseToJsonElement(SingBoxConfigCompiler().compile(profile, tunnelPolicy).getOrThrow()).jsonObject

    private fun dnsDomainSuffixes(root: JsonObject): List<String> {
        val rules = root["dns"]!!.jsonObject["rules"]!!.jsonArray.map { it.jsonObject }
        return stringList(rules.first { it.containsKey("domain_suffix") }["domain_suffix"]!!)
    }

    private fun routeDomainSuffixes(root: JsonObject): List<String> {
        val rules = root["route"]!!.jsonObject["rules"]!!.jsonArray.map { it.jsonObject }
        return stringList(rules.first { it.containsKey("domain_suffix") }["domain_suffix"]!!)
    }

    private fun stringList(element: kotlinx.serialization.json.JsonElement): List<String> =
        element.jsonArray.map { it.jsonPrimitive.content }

    private fun outbound(json: String) =
        Json.parseToJsonElement(json).jsonObject["outbounds"]!!.jsonArray.first().jsonObject
}
