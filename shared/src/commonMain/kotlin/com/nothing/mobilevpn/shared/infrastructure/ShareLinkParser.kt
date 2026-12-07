package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.RetainedParam
import com.nothing.mobilecore.shared.domain.RetainedReason
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VlessUuid
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpPolicy
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Разбор share-link, которые отдают 3x-ui и Xray и которые умеет этот форк. */
object ShareLinkParser {
    private val deferred = setOf(
        "hysteria", "hysteria2", "hy2", "tuic", "wg", "wireguard", "awg", "mtproto", "masque",
    )
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(link: String): VlessProfile {
        val trimmed = link.trim()
        ensure(trimmed.isNotBlank()) { VpnError.LinkInvalid }
        val scheme = schemeOf(trimmed)
        return when (scheme) {
            "vless" -> VlessLinkParser.parse(trimmed)
            "vmess" -> parseVmess(trimmed)
            "trojan" -> parseTrojan(trimmed)
            "ss" -> parseShadowsocks(trimmed)
            in deferred -> vpnFail(VpnError.LinkSchemeDeferred)
            else -> vpnFail(VpnError.LinkNotVless)
        }
    }

    fun isDeferred(link: String): Boolean = schemeOf(link.trim()) in deferred

    fun isSupported(link: String): Boolean = schemeOf(link.trim()) in setOf("vless", "vmess", "trojan", "ss")

    private fun schemeOf(link: String): String = link.substringBefore(':').lowercase()

    private fun parseTrojan(link: String): VlessProfile {
        val authority = LinkCodec.authority(link, "trojan")
        ensure(authority.userInfo.isNotBlank()) { VpnError.ProfileSecretUnavailable }
        val asVless = rewriteUser(link, placeholderUuid, "vless")
        val parsed = VlessLinkParser.parse(asVless)
        return parsed.copy(
            protocol = ProxyProtocol.TROJAN,
            uuid = "",
            password = authority.userInfo,
            encryption = "none",
            sourceLink = link.trim(),
            id = VlessLinkParser.stableId(
                parsed.copy(protocol = ProxyProtocol.TROJAN, uuid = "", password = authority.userInfo),
            ),
        )
    }

    private fun parseShadowsocks(link: String): VlessProfile {
        val trimmed = link.trim()
        val (method, password, host, port, query, fragment) = splitShadowsocks(trimmed)
        val bag = LinkCodec.parseQuery(query)
        val retained = bag.values
            .filterKeys { it.lowercase() !in setOf("plugin", "remarks") }
            .map { (key, value) -> RetainedParam(key, value, RetainedReason.NOT_IN_CORE) }
        val pluginRaw = bag.values["plugin"]
        val plugin = pluginRaw?.substringBefore(';')?.takeIf { it.isNotEmpty() }
        val pluginOptions = pluginRaw?.substringAfter(';', "")?.takeIf { it.isNotEmpty() }
        val name = LinkCodec.sanitizeName(
            fragment?.let(LinkCodec::decodeUrl).orEmpty(),
            "$host:$port",
        )
        val profile = VlessProfile(
            id = "",
            name = name,
            uuid = "",
            host = host,
            port = port,
            protocol = ProxyProtocol.SHADOWSOCKS,
            type = VlessTransport.TCP,
            security = VlessSecurity.NONE,
            password = password,
            ssMethod = method,
            plugin = plugin,
            pluginOptions = pluginOptions,
            sourceLink = trimmed,
            retained = retained,
            extraQuery = bag.values.filterKeys { it.lowercase() !in setOf("plugin") },
            conflicts = bag.conflicts,
        )
        return profile.copy(id = VlessLinkParser.stableId(profile))
    }

    private data class SsParts(
        val method: String,
        val password: String,
        val host: String,
        val port: Int,
        val query: String?,
        val fragment: String?,
    )

    private fun splitShadowsocks(link: String): SsParts {
        val body = link.substringAfter("://")
        if ('@' in body.substringBefore('#')) {
            val authority = LinkCodec.authority(link, "ss")
            val user = decodeUser(authority.userInfo)
            val method = user.substringBefore(':')
            val password = user.substringAfter(':', "")
            ensure(method.isNotBlank() && password.isNotBlank()) { VpnError.LinkInvalid }
            return SsParts(method, password, authority.host, authority.port, authority.query, authority.fragment)
        }
        val decoded = LinkCodec.decodeBase64Utf8(body.substringBefore('#')) ?: vpnFail(VpnError.LinkInvalid)
        val hash = decoded.substringAfter('#', "")
        val main = decoded.substringBefore('#')
        val query = main.substringAfter('?', "")
        val hostPart = main.substringBefore('?')
        ensure('@' in hostPart) { VpnError.LinkInvalid }
        val user = hostPart.substringBefore('@')
        val hostPort = hostPart.substringAfter('@')
        val (host, port) = LinkCodec.splitHostPort(hostPort)
        val method = user.substringBefore(':')
        val password = user.substringAfter(':', "")
        ensure(method.isNotBlank() && password.isNotBlank()) { VpnError.LinkInvalid }
        return SsParts(method, password, host, port, query.ifBlank { null }, hash.ifBlank { null })
    }

    private fun parseVmess(link: String): VlessProfile {
        val payload = link.trim().substringAfter("://").substringBefore('#')
        val text = LinkCodec.decodeBase64Utf8(LinkCodec.decodeUrl(payload)) ?: vpnFail(VpnError.LinkInvalid)
        val objectNode = json.parseToJsonElement(text) as? JsonObject ?: vpnFail(VpnError.LinkInvalid)
        fun field(name: String): String? = objectNode[name]?.let { element ->
            (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
        val host = field("add") ?: vpnFail(VpnError.LinkInvalidHostOrPort)
        val port = field("port")?.toIntOrNull() ?: vpnFail(VpnError.LinkInvalidHostOrPort)
        ensure(port in 1..65535) { VpnError.LinkInvalidHostOrPort }
        val uuid = field("id") ?: vpnFail(VpnError.LinkInvalidUuid)
        ensure(VlessUuid.isValid(uuid)) { VpnError.LinkInvalidUuid }
        val network = field("net") ?: VlessTransport.TCP.wire
        val security = when (field("tls")?.lowercase()) {
            "reality" -> VlessSecurity.REALITY
            "none", "", null -> VlessSecurity.NONE
            else -> VlessSecurity.TLS
        }
        val type = VlessTransport.fromLink(network) ?: vpnFail(VpnError.LinkUnsupported)
        val xhttp = type == VlessTransport.XHTTP
        val extraRaw = xhttpExtraFromVmess(objectNode)
        val parsedExtra = if (xhttp && extraRaw != null) XhttpExtraParser.parse(extraRaw) else null
        val mode = if (xhttp) {
            XhttpMode.parse(field("type") ?: field("mode") ?: parsedExtra?.mode ?: XhttpMode.AUTO.wire)
                ?: vpnFail(VpnError.XhttpInvalid)
        } else {
            XhttpMode.AUTO
        }
        val path = field("path")
        val hostHeader = field("host")
        if (security == VlessSecurity.REALITY) ensure(!field("pbk").isNullOrBlank()) { VpnError.LinkRealityIncomplete }
        val retained = parsedExtra?.retained.orEmpty().toMutableList()
        if (!xhttp && field("type") != null && field("type") != "none") {
            retained += RetainedParam("headerType", field("type").orEmpty(), RetainedReason.NOT_IN_CORE)
        }
        field("authority")?.let { retained += RetainedParam("authority", it, RetainedReason.NOT_IN_CORE) }
        field("fm")?.let { retained += RetainedParam("fm", it, RetainedReason.NOT_IN_CORE) }
        val profile = VlessProfile(
            id = "",
            name = LinkCodec.sanitizeName(field("ps").orEmpty(), "$host:$port"),
            uuid = uuid,
            host = host,
            port = port,
            protocol = ProxyProtocol.VMESS,
            type = type,
            security = security,
            vmessSecurity = field("scy") ?: "auto",
            alterId = field("aid")?.toIntOrNull() ?: 0,
            sni = field("sni"),
            alpn = field("alpn")?.split(',')?.mapNotNull { it.trim().takeIf { part -> part.isNotEmpty() } }.orEmpty(),
            fingerprint = field("fp"),
            realityPublicKey = field("pbk"),
            realityShortId = field("sid"),
            wsPath = path?.takeIf { type.ownsPath() },
            wsHost = hostHeader?.takeIf { type.ownsHost() },
            grpcServiceName = if (type == VlessTransport.GRPC) path else null,
            xhttpPath = if (xhttp) path else null,
            xhttpHost = if (xhttp) hostHeader else null,
            xhttpMode = mode,
            xhttpExtra = if (xhttp) parsedExtra?.extra else null,
            tlsExtras = com.nothing.mobilecore.shared.domain.TlsExtras(
                realityMlkem = security == VlessSecurity.REALITY && field("support-x25519mlkem768") == "true",
                echConfig = field("ech")?.let { listOf(it) }.orEmpty(),
            ),
            transportExtras = com.nothing.mobilecore.shared.domain.TransportExtras(
                kcpMtu = field("mtu")?.toLongOrNull()?.takeIf { type == VlessTransport.KCP },
                kcpTti = field("tti")?.toLongOrNull()?.takeIf { type == VlessTransport.KCP },
                httpHosts = if (type == VlessTransport.HTTP) {
                    hostHeader?.split(',').orEmpty().filter { it.isNotBlank() }
                } else {
                    emptyList()
                },
            ),
            sourceLink = link.trim(),
            retained = retained,
            conflicts = parsedExtra?.conflicts.orEmpty(),
        )
        XhttpPolicy.requireValid(profile)
        return profile.copy(id = VlessLinkParser.stableId(profile))
    }

    private fun xhttpExtraFromVmess(objectNode: JsonObject): String? {
        val keys = setOf(
            "xPaddingBytes", "x_padding_bytes", "xmux", "headers", "downloadSettings", "noGRPCHeader",
            "scMaxEachPostBytes", "scMinPostsIntervalMs", "sessionPlacement", "sessionIDPlacement",
            "uplinkHTTPMethod", "uplinkDataPlacement", "xPaddingObfsMode",
        )
        val picked = objectNode.filterKeys { it in keys }
        if (picked.isEmpty()) return null
        return JsonObject(picked).toString()
    }

    private fun decodeUser(userInfo: String): String = LinkCodec.decodeBase64Utf8(userInfo) ?: userInfo

    private fun rewriteUser(link: String, user: String, to: String): String {
        val rest = link.trim().substringAfter("://").substringAfter('@')
        return "$to://$user@$rest"
    }

    private const val placeholderUuid = "00000000-0000-4000-8000-000000000000"
}
