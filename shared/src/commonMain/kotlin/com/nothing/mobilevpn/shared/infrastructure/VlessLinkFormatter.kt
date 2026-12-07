package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.VlessEncryption
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.canonicalJson
import com.nothing.mobilecore.shared.domain.ensure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okio.ByteString.Companion.encodeUtf8

object VlessLinkFormatter {
    private val json = Json { ignoreUnknownKeys = true }

    /** Ссылка из текущей модели. Исходный `sourceLink` сюда не подставляется. */
    fun export(profile: VlessProfile): String = format(profile)

    fun format(profile: VlessProfile): String = when (profile.protocol) {
        ProxyProtocol.VLESS -> formatVless(profile)
        ProxyProtocol.VMESS -> formatVmess(profile)
        ProxyProtocol.TROJAN -> formatTrojan(profile)
        ProxyProtocol.SHADOWSOCKS -> formatShadowsocks(profile)
    }

    private fun formatVless(profile: VlessProfile): String {
        ensure(profile.uuid.isNotBlank()) { VpnError.ProfileSecretUnavailable }
        val query = baseQuery(profile)
        query["encryption"] = profile.encryption.ifBlank { VlessEncryption.NONE.wire }
        profile.flow?.let { query["flow"] = it }
        return link("vless", profile.uuid, profile, query)
    }

    private fun formatTrojan(profile: VlessProfile): String {
        ensure(!profile.password.isNullOrBlank()) { VpnError.ProfileSecretUnavailable }
        return link("trojan", profile.password.orEmpty(), profile, baseQuery(profile))
    }

    private fun formatVmess(profile: VlessProfile): String {
        ensure(profile.uuid.isNotBlank()) { VpnError.ProfileSecretUnavailable }
        val fields = linkedMapOf<String, String>(
            "v" to "2",
            "ps" to profile.name,
            "add" to profile.host,
            "port" to profile.port.toString(),
            "id" to profile.uuid,
            "scy" to profile.vmessSecurity,
            "net" to profile.type.wire,
            "tls" to profile.security.wire,
        )
        profile.sni?.let { fields["sni"] = it }
        profile.fingerprint?.let { fields["fp"] = it }
        if (profile.alpn.isNotEmpty()) fields["alpn"] = profile.alpn.joinToString(",")
        when (profile.type) {
            VlessTransport.XHTTP -> {
                profile.xhttpPath?.let { fields["path"] = it }
                profile.xhttpHost?.let { fields["host"] = it }
                fields["type"] = profile.xhttpMode.wire
            }
            VlessTransport.GRPC -> profile.grpcServiceName?.let { fields["path"] = it }
            VlessTransport.WS, VlessTransport.HTTPUPGRADE -> {
                profile.wsPath?.let { fields["path"] = it }
                profile.wsHost?.let { fields["host"] = it }
            }
            VlessTransport.HTTP -> {
                profile.wsPath?.let { fields["path"] = it }
                profile.transportExtras.httpHosts.takeIf { it.isNotEmpty() }?.let { fields["host"] = it.joinToString(",") }
            }
            else -> Unit
        }
        profile.realityPublicKey?.let { fields["pbk"] = it }
        profile.realityShortId?.let { fields["sid"] = it }
        val encoded = json.encodeToString(JsonObject.serializer(), JsonObject(fields.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }))
        return "vmess://${encoded.encodeUtf8().base64()}"
    }

    private fun formatShadowsocks(profile: VlessProfile): String {
        ensure(!profile.password.isNullOrBlank() && !profile.ssMethod.isNullOrBlank()) { VpnError.ProfileSecretUnavailable }
        val user = "${profile.ssMethod}:${profile.password}".encodeUtf8().base64().trimEnd('=')
        val query = linkedMapOf<String, String>()
        val plugin = listOfNotNull(profile.plugin, profile.pluginOptions).joinToString(";").takeIf { it.isNotEmpty() }
        plugin?.let { query["plugin"] = it }
        appendRetainedQuery(profile, query)
        return link("ss", user, profile, query, encodeUser = false)
    }

    private fun baseQuery(profile: VlessProfile): LinkedHashMap<String, String> {
        val query = linkedMapOf<String, String>()
        query["security"] = profile.security.wire
        query["type"] = profile.type.wire
        profile.sni?.let { query["sni"] = it }
        profile.fingerprint?.let { query["fp"] = it }
        if (profile.alpn.isNotEmpty()) query["alpn"] = profile.alpn.joinToString(",")
        profile.realityPublicKey?.let { query["pbk"] = it }
        profile.realityShortId?.let { query["sid"] = it }
        if (profile.tlsExtras.realityMlkem) query["support-x25519mlkem768"] = "true"
        if (profile.tlsExtras.insecure) query["insecure"] = "1"
        profile.tlsExtras.echConfig.firstOrNull()?.let { query["ech"] = it }
        if (profile.tlsExtras.cipherSuites.isNotEmpty()) query["cs"] = profile.tlsExtras.cipherSuites.joinToString(",")
        if (profile.tlsExtras.certificatePins.isNotEmpty()) query["pcs"] = profile.tlsExtras.certificatePins.joinToString(",")
        if (profile.tlsExtras.fragment) query["fragment"] = "1"
        if (profile.tcpFastOpen) query["tfo"] = "1"
        profile.packetEncoding?.let { query["packetEncoding"] = it }
        when (profile.type) {
            VlessTransport.XHTTP -> {
                profile.xhttpPath?.let { query["path"] = it }
                profile.xhttpHost?.let { query["host"] = it }
                query["mode"] = profile.xhttpMode.wire
                extraJson(profile)?.let { query["extra"] = it }
            }
            VlessTransport.WS, VlessTransport.HTTPUPGRADE -> {
                profile.wsPath?.let { query["path"] = it }
                profile.wsHost?.let { query["host"] = it }
                profile.transportExtras.wsEarlyData?.let { query["ed"] = it.toString() }
                profile.transportExtras.wsEarlyDataHeader?.let { query["eh"] = it }
            }
            VlessTransport.HTTP -> {
                profile.wsPath?.let { query["path"] = it }
                profile.transportExtras.httpHosts.takeIf { it.isNotEmpty() }?.let { query["host"] = it.joinToString(",") }
                profile.transportExtras.httpMethod?.let { query["method"] = it }
            }
            VlessTransport.GRPC -> profile.grpcServiceName?.let { query["serviceName"] = it }
            VlessTransport.KCP -> {
                profile.transportExtras.kcpMtu?.let { query["mtu"] = it.toString() }
                profile.transportExtras.kcpTti?.let { query["tti"] = it.toString() }
                profile.transportExtras.kcpHeader?.let { query["headerType"] = it }
                profile.transportExtras.kcpSeed?.let { query["seed"] = it }
            }
            else -> Unit
        }
        appendRetainedQuery(profile, query)
        return query
    }

    private fun appendRetainedQuery(profile: VlessProfile, query: LinkedHashMap<String, String>) {
        profile.extraQuery.forEach { (key, value) -> query.putIfAbsent(key, value) }
        profile.retained.forEach { param ->
            if (!param.path.startsWith("extra.") && !param.path.contains('.')) query.putIfAbsent(param.path, param.value)
        }
    }

    private fun extraJson(profile: VlessProfile): String? {
        val base = profile.xhttpExtra?.canonicalJson()
        val extras = profile.retained.filter { it.path.startsWith("extra.") && it.path.count { char -> char == '.' } == 1 }
        if (base == null && extras.isEmpty()) return null
        val merged = linkedMapOf<String, kotlinx.serialization.json.JsonElement>()
        if (base != null) merged.putAll(json.parseToJsonElement(base).jsonObject)
        extras.forEach { param ->
            val key = param.path.removePrefix("extra.")
            val element = runCatching { json.parseToJsonElement(param.value) }.getOrNull() ?: return@forEach
            merged.putIfAbsent(key, element)
        }
        if (merged.isEmpty()) return null
        return json.encodeToString(JsonObject.serializer(), JsonObject(merged))
    }

    private fun link(
        scheme: String,
        user: String,
        profile: VlessProfile,
        query: Map<String, String>,
        encodeUser: Boolean = true,
    ): String {
        val userText = if (encodeUser) LinkCodec.encode(user) else user
        val host = LinkCodec.bracketHost(profile.host)
        val encodedQuery = query.entries.joinToString("&") { "${LinkCodec.encode(it.key)}=${LinkCodec.encode(it.value)}" }
        val suffix = if (encodedQuery.isEmpty()) "" else "?$encodedQuery"
        return "$scheme://$userText@$host:${profile.port}$suffix#${LinkCodec.encode(profile.name)}"
    }
}
