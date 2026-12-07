package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.RetainedParam
import com.nothing.mobilecore.shared.domain.RetainedReason
import com.nothing.mobilecore.shared.domain.TlsExtras
import com.nothing.mobilecore.shared.domain.TransportExtras
import com.nothing.mobilecore.shared.domain.VlessEncryption
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VlessUuid
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpPolicy
import com.nothing.mobilecore.shared.domain.canonicalJson
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.isEffective
import com.nothing.mobilecore.shared.domain.vpnFail
import okio.ByteString.Companion.toByteString

object VlessLinkParser {
    fun parse(link: String): VlessProfile {
        val trimmed = link.trim()
        ensure(trimmed.isNotBlank()) { VpnError.LinkInvalid }
        val authority = LinkCodec.authority(trimmed, "vless")
        ensure(VlessUuid.isValid(authority.userInfo)) { VpnError.LinkInvalidUuid }
        val bag = LinkCodec.parseQuery(authority.query)
        val query = bag.values
        val rawType = query["type"] ?: VlessTransport.TCP.wire
        val type = mapTransport(rawType)
        val security = VlessSecurity.parse(query["security"] ?: VlessSecurity.TLS.wire) ?: vpnFail(VpnError.LinkUnsupported)
        val encryption = parseEncryption(query["encryption"])
        val xhttp = type == VlessTransport.XHTTP
        val parsedExtra = if (xhttp) XhttpExtraParser.parse(query["extra"]) else null
        val conflicts = bag.conflicts.toMutableList()
        parsedExtra?.conflicts?.let { conflicts += it }

        val queryMode = query["mode"]
        val extraMode = parsedExtra?.mode
        if (xhttp && queryMode != null && extraMode != null && !queryMode.equals(extraMode, ignoreCase = true)) {
            conflicts += "mode"
        }
        val mode = if (xhttp) {
            XhttpMode.parse(queryMode ?: extraMode ?: XhttpMode.AUTO.wire) ?: vpnFail(VpnError.XhttpInvalid)
        } else {
            XhttpMode.AUTO
        }

        val paddingQuery = query["x_padding_bytes"] ?: query["xPaddingBytes"]
        var xhttpExtra = parsedExtra?.extra
        if (xhttp && paddingQuery != null) {
            val current = xhttpExtra?.xPaddingBytes
            if (current != null && current != paddingQuery) conflicts += "xPaddingBytes"
            xhttpExtra = (xhttpExtra ?: XhttpExtra()).copy(xPaddingBytes = paddingQuery)
        }

        val path = query["path"]
        val hostHeader = query["host"]
        val grpcService = query["serviceName"] ?: query["servicename"]
        val sni = (query["sni"] ?: query["serverName"] ?: query["servername"])?.takeIf { it.isNotEmpty() }
        val fingerprint = query["fp"]?.takeIf { it.isNotEmpty() }
        val alpn = query["alpn"]?.split(',', ';')?.mapNotNull { it.trim().takeIf { part -> part.isNotEmpty() } }.orEmpty()
        val pbk = query["pbk"]?.takeIf { it.isNotEmpty() }
        val sid = query["sid"]?.takeIf { it.isNotEmpty() }
        if (security == VlessSecurity.REALITY) ensure(pbk != null) { VpnError.LinkRealityIncomplete }

        val retained = mutableListOf<RetainedParam>()
        parsedExtra?.retained?.let { retained += it }
        val extraQuery = linkedMapOf<String, String>()
        for ((key, value) in query) {
            if (isConsumed(key, xhttp, type)) continue
            if (key.equals("fragment", ignoreCase = true) && truthy(value)) continue
            extraQuery[key] = value
            retained += RetainedParam(key, value, reasonFor(key, type))
        }

        val name = LinkCodec.sanitizeName(
            if (authority.fragment.isNullOrBlank()) "" else LinkCodec.decodeUrl(authority.fragment),
            "${authority.host}:${authority.port}",
        )
        val profile = VlessProfile(
            id = "",
            name = name,
            uuid = authority.userInfo,
            host = authority.host,
            port = authority.port,
            protocol = ProxyProtocol.VLESS,
            type = type,
            security = security,
            encryption = encryption,
            sni = sni,
            alpn = alpn,
            fingerprint = fingerprint,
            flow = if (xhttp) null else query["flow"]?.takeIf { it.isNotEmpty() },
            realityPublicKey = if (security == VlessSecurity.REALITY) pbk else null,
            realityShortId = if (security == VlessSecurity.REALITY) sid else null,
            wsPath = path?.takeIf { type.ownsPath() },
            wsHost = hostHeader?.takeIf { type.ownsHost() },
            grpcServiceName = if (type == VlessTransport.GRPC) grpcService else null,
            xhttpPath = if (xhttp) path else null,
            xhttpHost = if (xhttp) hostHeader else null,
            xhttpMode = mode,
            xhttpExtra = if (xhttp) xhttpExtra else null,
            extraQuery = extraQuery,
            packetEncoding = query["packetEncoding"]?.takeIf { it.isNotEmpty() },
            tcpFastOpen = truthy(query["tfo"] ?: query["tcp-fast-open"] ?: query["tcp_fast_open"]),
            tlsExtras = tlsExtras(query, security),
            transportExtras = transportExtras(query, type, hostHeader),
            sourceLink = trimmed,
            retained = retained,
            conflicts = conflicts.distinct(),
        )
        XhttpPolicy.requireValid(profile)
        return profile.copy(id = stableId(profile))
    }

    private fun mapTransport(raw: String): VlessTransport =
        VlessTransport.fromLink(raw) ?: vpnFail(VpnError.LinkUnsupported)

    private fun parseEncryption(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value.equals(VlessEncryption.NONE.wire, ignoreCase = true)) return VlessEncryption.NONE.wire
        if (value.startsWith("mlkem768x25519plus.")) return value
        vpnFail(VpnError.LinkUnsupported)
    }

    private fun tlsExtras(query: Map<String, String>, security: VlessSecurity): TlsExtras {
        val ech = query["ech"]?.takeIf { it.isNotEmpty() }
        val pins = query["pcs"]?.split(',')?.mapNotNull { it.trim().takeIf { pin -> pin.isNotEmpty() } }.orEmpty()
        val ciphers = query["cs"]?.split(',')?.mapNotNull { it.trim().takeIf { item -> item.isNotEmpty() } }.orEmpty()
        val fragment = query["fragment"]
        val fragmentBool = fragment == "1" || fragment.equals("true", ignoreCase = true)
        return TlsExtras(
            insecure = truthy(query["insecure"] ?: query["allowInsecure"] ?: query["skip-cert-verify"]),
            cipherSuites = ciphers,
            certificatePins = pins,
            fragment = fragmentBool,
            echConfig = if (ech != null && security != VlessSecurity.REALITY) listOf(ech) else emptyList(),
            realityMlkem = security == VlessSecurity.REALITY && truthy(
                query["support-x25519mlkem768"] ?: query["supportX25519MLKEM768"],
            ),
        )
    }

    private fun transportExtras(query: Map<String, String>, type: VlessTransport, hostHeader: String?): TransportExtras {
        val hosts = hostHeader?.split(',')?.mapNotNull { it.trim().takeIf { host -> host.isNotEmpty() } }.orEmpty()
        return TransportExtras(
            wsEarlyData = query["ed"]?.toLongOrNull(),
            wsEarlyDataHeader = query["eh"]?.takeIf { it.isNotEmpty() },
            httpHosts = if (type == VlessTransport.HTTP) hosts else emptyList(),
            httpMethod = query["method"]?.takeIf { type == VlessTransport.HTTP && it.isNotEmpty() },
            kcpMtu = query["mtu"]?.toLongOrNull()?.takeIf { type == VlessTransport.KCP },
            kcpTti = query["tti"]?.toLongOrNull()?.takeIf { type == VlessTransport.KCP },
            kcpUplink = (query["uplinkCapacity"] ?: query["uplink_capacity"])?.toLongOrNull()
                ?.takeIf { type == VlessTransport.KCP },
            kcpDownlink = (query["downlinkCapacity"] ?: query["downlink_capacity"])?.toLongOrNull()
                ?.takeIf { type == VlessTransport.KCP },
            kcpCongestion = type == VlessTransport.KCP && truthy(query["congestion"]),
            kcpHeader = query["headerType"]?.takeIf { type == VlessTransport.KCP && it.isNotEmpty() && it != "none" },
            kcpSeed = query["seed"]?.takeIf { type == VlessTransport.KCP && it.isNotEmpty() },
        )
    }

    private fun isConsumed(key: String, xhttp: Boolean, type: VlessTransport): Boolean {
        val folded = key.lowercase()
        if (folded in consumed || key == "serverName") return true
        if (xhttp && folded in xhttpConsumed) return true
        if ((type == VlessTransport.WS || type == VlessTransport.HTTPUPGRADE) && folded in setOf("ed", "eh")) return true
        if (type == VlessTransport.HTTP && folded == "method") return true
        if (type == VlessTransport.KCP && folded in kcpConsumed) return true
        return false
    }

    private val consumed = setOf(
        "type", "security", "encryption", "fp", "alpn", "sni", "servername", "flow", "pbk", "sid",
        "path", "host", "servicename", "insecure", "allowinsecure", "skip-cert-verify",
        "ech", "cs", "pcs", "tfo", "tcp-fast-open", "tcp_fast_open", "packetencoding",
        "support-x25519mlkem768", "supportx25519mlkem768",
    )

    private val kcpConsumed = setOf(
        "mtu", "tti", "uplinkcapacity", "downlinkcapacity", "uplink_capacity", "downlink_capacity",
        "congestion", "seed", "headertype",
    )

    private val xhttpConsumed = setOf("mode", "extra", "x_padding_bytes", "xpaddingbytes")

    private fun reasonFor(key: String, type: VlessTransport): RetainedReason {
        val folded = key.lowercase()
        val structural = folded in setOf("headertype", "spx", "pqv", "vcn", "fm", "authority", "fragment") ||
            (folded == "mode" && type == VlessTransport.GRPC)
        return if (structural) RetainedReason.NOT_IN_CORE else RetainedReason.UNKNOWN
    }

    private fun truthy(value: String?): Boolean =
        value == "1" || value.equals("true", ignoreCase = true)

    internal fun stableId(profile: VlessProfile): String {
        val xhttpKey = if (profile.type == VlessTransport.XHTTP) {
            "|${profile.xhttpPath}|${profile.xhttpHost}|${profile.xhttpMode.wire}|${profile.xhttpExtra?.canonicalJson().orEmpty()}"
        } else {
            ""
        }
        val legacy = "${profile.uuid}|${profile.host}|${profile.port}|${profile.type.wire}|${profile.security.wire}|" +
            "${profile.sni}|${profile.flow}|${profile.wsPath}|${profile.wsHost}|${profile.grpcServiceName}$xhttpKey"
        val suffix = buildString {
            fun add(name: String, value: String?) {
                if (!value.isNullOrEmpty()) append("|$name=$value")
            }
            if (profile.protocol != ProxyProtocol.VLESS) add("protocol", profile.protocol.wire)
            add("packet", profile.packetEncoding)
            if (profile.tlsExtras.realityMlkem) add("mlkem", "1")
            if (profile.tlsExtras.insecure) add("insecure", "1")
            if (profile.tcpFastOpen) add("tfo", "1")
            add("ech", profile.tlsExtras.echConfig.firstOrNull())
            profile.multiplex?.takeIf { it.isEffective() }?.let { mux ->
                add("mux", mux.protocol ?: if (mux.enabled) "1" else null)
            }
            add("download", profile.xhttpExtra?.download?.server)
        }
        val hash = (legacy + suffix).encodeToByteArray().toByteString().sha256().hex()
        return hash.take(16).lowercase()
    }
}
