package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.RetainedParam
import com.nothing.mobilecore.shared.domain.RetainedReason
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpXmux
import com.nothing.mobilecore.shared.domain.vpnFail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Разбор JSON `extra` из ссылки. Пустая строка — поле отсутствует.
 * Неизвестный ключ не роняет импорт: он остаётся в [Parsed.retained].
 */
internal object XhttpExtraParser {
    data class Parsed(
        val mode: String?,
        val extra: XhttpExtra?,
        val retained: List<RetainedParam>,
        val conflicts: List<String>,
    )

    private val json = Json { isLenient = false }

    private val aliases = mapOf(
        "headers" to "headers",
        "xpaddingbytes" to "xPaddingBytes",
        "x_padding_bytes" to "xPaddingBytes",
        "xpaddingobfsmode" to "xPaddingObfsMode",
        "x_padding_obfs_mode" to "xPaddingObfsMode",
        "xpaddingkey" to "xPaddingKey",
        "x_padding_key" to "xPaddingKey",
        "xpaddingheader" to "xPaddingHeader",
        "x_padding_header" to "xPaddingHeader",
        "xpaddingplacement" to "xPaddingPlacement",
        "x_padding_placement" to "xPaddingPlacement",
        "xpaddingmethod" to "xPaddingMethod",
        "x_padding_method" to "xPaddingMethod",
        "uplinkhttpmethod" to "uplinkHTTPMethod",
        "uplink_http_method" to "uplinkHTTPMethod",
        "sessionidplacement" to "sessionPlacement",
        "sessionplacement" to "sessionPlacement",
        "session_placement" to "sessionPlacement",
        "sessionidkey" to "sessionKey",
        "sessionkey" to "sessionKey",
        "session_key" to "sessionKey",
        "seqplacement" to "seqPlacement",
        "seq_placement" to "seqPlacement",
        "seqkey" to "seqKey",
        "seq_key" to "seqKey",
        "uplinkdataplacement" to "uplinkDataPlacement",
        "uplink_data_placement" to "uplinkDataPlacement",
        "uplinkdatakey" to "uplinkDataKey",
        "uplink_data_key" to "uplinkDataKey",
        "uplinkchunksize" to "uplinkChunkSize",
        "uplink_chunk_size" to "uplinkChunkSize",
        "nogrpcheader" to "noGRPCHeader",
        "no_grpc_header" to "noGRPCHeader",
        "scmaxeachpostbytes" to "scMaxEachPostBytes",
        "sc_max_each_post_bytes" to "scMaxEachPostBytes",
        "scminpostsintervalms" to "scMinPostsIntervalMs",
        "sc_min_posts_interval_ms" to "scMinPostsIntervalMs",
        "sessionidtable" to "sessionIdTable",
        "session_id_table" to "sessionIdTable",
        "sessionidlength" to "sessionIdLength",
        "session_id_length" to "sessionIdLength",
        "congestioncontroller" to "congestionController",
        "congestion_controller" to "congestionController",
        "cwnd" to "cwnd",
        "xmux" to "xmux",
        "mode" to "mode",
        "downloadsettings" to "download",
        "download" to "download",
    )

    private val serverOnly = setOf(
        "nosseheader", "no_sse_header",
        "scmaxbufferedposts", "sc_max_buffered_posts",
        "scstreamupserversecs", "sc_stream_up_server_secs",
        "servermaxheaderbytes", "server_max_header_bytes",
        "trustedxforwardedfor", "trusted_x_forwarded_for",
        "domainstrategy", "domain_strategy",
    )

    fun parse(raw: String?): Parsed {
        if (raw.isNullOrBlank()) return Parsed(mode = null, extra = null, retained = emptyList(), conflicts = emptyList())
        val element = parseElement(raw) ?: vpnFail(VpnError.XhttpInvalid)
        val objectNode = element as? JsonObject ?: vpnFail(VpnError.XhttpInvalid)
        return parseObject(objectNode)
    }

    private fun parseElement(raw: String): JsonElement? {
        parseJson(raw)?.let { return it }
        val decoded = LinkCodec.decodeBase64Utf8(raw) ?: return null
        return parseJson(decoded)
    }

    private fun parseJson(raw: String): JsonElement? = try {
        json.parseToJsonElement(raw)
    } catch (_: Exception) {
        null
    }

    private fun parseObject(objectNode: JsonObject): Parsed {
        val retained = mutableListOf<RetainedParam>()
        val conflicts = mutableListOf<String>()
        val fields = linkedMapOf<String, JsonElement>()
        for ((key, value) in objectNode) {
            if (value is JsonPrimitive && value.isString && value.content.isBlank()) continue
            if (value is JsonArray && value.isEmpty()) continue
            val folded = key.filter { it != '_' }.lowercase()
            if (folded in serverOnly || key.lowercase() in serverOnly) {
                retained += RetainedParam("extra.$key", value.toString(), RetainedReason.SERVER_ONLY)
                continue
            }
            val canonical = aliases[key.lowercase()] ?: aliases[folded]
            if (canonical == null) {
                retained += RetainedParam("extra.$key", value.toString(), RetainedReason.UNKNOWN)
                continue
            }
            val previous = fields.put(canonical, value)
            if (previous != null && previous.toString() != value.toString()) conflicts += "extra.$canonical"
        }
        val mode = fields.remove("mode")?.asLooseText()
        val download = fields.remove("download")?.asDownload(retained, conflicts)
        val extra = XhttpExtra(
            headers = fields.remove("headers")?.asStringMap(),
            xPaddingBytes = fields.remove("xPaddingBytes")?.asRangeText(),
            xPaddingObfsMode = fields.remove("xPaddingObfsMode")?.asLooseBoolean(),
            xPaddingKey = fields.remove("xPaddingKey")?.asLooseText(),
            xPaddingHeader = fields.remove("xPaddingHeader")?.asLooseText(),
            xPaddingPlacement = fields.remove("xPaddingPlacement")?.asLooseText(),
            xPaddingMethod = fields.remove("xPaddingMethod")?.asLooseText(),
            uplinkHTTPMethod = fields.remove("uplinkHTTPMethod")?.asLooseText(),
            sessionPlacement = fields.remove("sessionPlacement")?.asLooseText(),
            sessionKey = fields.remove("sessionKey")?.asLooseText(),
            seqPlacement = fields.remove("seqPlacement")?.asLooseText(),
            seqKey = fields.remove("seqKey")?.asLooseText(),
            uplinkDataPlacement = fields.remove("uplinkDataPlacement")?.asLooseText(),
            uplinkDataKey = fields.remove("uplinkDataKey")?.asLooseText(),
            uplinkChunkSize = fields.remove("uplinkChunkSize")?.asRangeText(),
            noGRPCHeader = fields.remove("noGRPCHeader")?.asLooseBoolean(),
            scMaxEachPostBytes = fields.remove("scMaxEachPostBytes")?.asRangeText(),
            scMinPostsIntervalMs = fields.remove("scMinPostsIntervalMs")?.asRangeText(),
            xmux = fields.remove("xmux")?.asXmux(conflicts),
            sessionIdTable = fields.remove("sessionIdTable")?.asLooseText(),
            sessionIdLength = fields.remove("sessionIdLength")?.asRangeText(),
            congestionController = fields.remove("congestionController")?.asLooseText(),
            cwnd = fields.remove("cwnd")?.asInt(),
            download = download,
        )
        val stored = if (extra == XhttpExtra() && retained.isEmpty()) null else extra.copy(download = download)
        val cleaned = if (stored == XhttpExtra()) null else stored
        return Parsed(mode = mode?.takeIf { it.isNotEmpty() }, extra = cleaned, retained = retained, conflicts = conflicts)
    }

    private fun JsonElement.asDownload(retained: MutableList<RetainedParam>, conflicts: MutableList<String>): XhttpDownload? {
        val objectNode = this as? JsonObject ?: vpnFail(VpnError.XhttpInvalid)
        if (objectNode.isEmpty()) return null
        val nested = objectNode["xhttpSettings"] as? JsonObject
        val nestedParsed = nested?.let { parseObject(it) }
        nestedParsed?.retained?.forEach { retained += it.copy(path = "extra.downloadSettings.${it.path.removePrefix("extra.")}") }
        nestedParsed?.conflicts?.forEach { conflicts += "extra.downloadSettings.$it" }
        val streamFields = linkedMapOf<String, JsonElement>()
        var server: String? = null
        var port: Int? = null
        var detour: String? = null
        var security: VlessSecurity = VlessSecurity.NONE
        var sni: String? = null
        var alpn = emptyList<String>()
        var fingerprint: String? = null
        var insecure = false
        var pbk: String? = null
        var sid: String? = null
        var mlkem = false
        for ((key, value) in objectNode) {
            if (key == "xhttpSettings") continue
            if (value is JsonPrimitive && value.isString && value.content.isBlank()) continue
            when (key.lowercase()) {
                "address", "server" -> server = value.asLooseText()
                "port", "server_port", "serverport" -> port = value.asInt()
                "detour" -> detour = value.asLooseText()
                "security" -> security = VlessSecurity.parse(value.asLooseText()) ?: VlessSecurity.TLS
                "sni", "servername" -> sni = value.asLooseText()
                "fp", "fingerprint" -> fingerprint = value.asLooseText()
                "alpn" -> alpn = value.asAlpn()
                "pbk", "publickey", "public_key" -> pbk = value.asLooseText()
                "sid", "shortid", "short_id" -> sid = value.asLooseText()
                "support-x25519mlkem768", "supportx25519mlkem768", "support_x25519mlkem768" ->
                    mlkem = value.asLooseBoolean() == true
                "insecure", "allowinsecure" -> insecure = value.asLooseBoolean() == true
                "tlssettings" -> applyTlsSettings(value) { nextSni, nextFp, nextAlpn ->
                    if (sni == null) sni = nextSni
                    if (fingerprint == null) fingerprint = nextFp
                    if (alpn.isEmpty()) alpn = nextAlpn
                }
                else -> {
                    val folded = key.filter { it != '_' }.lowercase()
                    val canonical = aliases[key.lowercase()] ?: aliases[folded]
                    if (canonical == null || canonical == "download" || canonical == "mode") {
                        retained += RetainedParam("extra.downloadSettings.$key", value.toString(), RetainedReason.UNKNOWN)
                    } else {
                        streamFields[canonical] = value
                    }
                }
            }
        }
        val overlay = if (streamFields.isEmpty()) null else parseObject(JsonObject(streamFields))
        overlay?.conflicts?.forEach { conflicts += it }
        overlay?.retained?.forEach { retained += it }
        val stream = (overlay?.extra ?: nestedParsed?.extra)?.copy(download = null)
        val download = XhttpDownload(
            server = server?.takeIf { it.isNotEmpty() },
            serverPort = port,
            detour = detour?.takeIf { it.isNotEmpty() },
            security = security,
            sni = sni?.takeIf { it.isNotEmpty() },
            alpn = alpn,
            fingerprint = fingerprint?.takeIf { it.isNotEmpty() },
            insecure = insecure,
            realityPublicKey = pbk?.takeIf { it.isNotEmpty() },
            realityShortId = sid?.takeIf { it.isNotEmpty() },
            realityMlkem = mlkem,
            stream = stream,
        )
        return if (download == XhttpDownload()) null else download
    }

    private fun applyTlsSettings(
        value: JsonElement,
        accept: (sni: String?, fingerprint: String?, alpn: List<String>) -> Unit,
    ) {
        val objectNode = value as? JsonObject ?: vpnFail(VpnError.XhttpInvalid)
        val serverName = (objectNode["serverName"] ?: objectNode["server_name"])?.asLooseText()
        val settings = objectNode["settings"] as? JsonObject
        val fingerprint = (settings?.get("fingerprint") ?: objectNode["fingerprint"])?.asLooseText()
        val alpn = (objectNode["alpn"] ?: settings?.get("alpn"))?.asAlpn().orEmpty()
        accept(serverName, fingerprint, alpn)
    }

    private fun JsonElement.asXmux(conflicts: MutableList<String>): XhttpXmux? {
        val objectNode = this as? JsonObject ?: vpnFail(VpnError.XhttpInvalid)
        if (objectNode.isEmpty()) return null
        val names = mapOf(
            "maxconcurrency" to "maxConcurrency",
            "max_concurrency" to "maxConcurrency",
            "maxconnections" to "maxConnections",
            "max_connections" to "maxConnections",
            "cmaxreusetimes" to "cMaxReuseTimes",
            "c_max_reuse_times" to "cMaxReuseTimes",
            "hmaxrequesttimes" to "hMaxRequestTimes",
            "h_max_request_times" to "hMaxRequestTimes",
            "hmaxreusablesecs" to "hMaxReusableSecs",
            "h_max_reusable_secs" to "hMaxReusableSecs",
            "hkeepaliveperiod" to "hKeepAlivePeriod",
            "h_keep_alive_period" to "hKeepAlivePeriod",
        )
        val fields = linkedMapOf<String, JsonElement>()
        for ((key, value) in objectNode) {
            if (value is JsonPrimitive && value.isString && value.content.isBlank()) continue
            val canonical = names[key.lowercase()]
            if (canonical == null) {
                conflicts += "extra.xmux.$key"
                continue
            }
            if (fields.put(canonical, value) != null) conflicts += "extra.xmux.$canonical"
        }
        val xmux = XhttpXmux(
            maxConcurrency = fields.remove("maxConcurrency")?.asRangeText(),
            maxConnections = fields.remove("maxConnections")?.asRangeText(),
            cMaxReuseTimes = fields.remove("cMaxReuseTimes")?.asRangeText(),
            hMaxRequestTimes = fields.remove("hMaxRequestTimes")?.asRangeText(),
            hMaxReusableSecs = fields.remove("hMaxReusableSecs")?.asRangeText(),
            hKeepAlivePeriod = fields.remove("hKeepAlivePeriod")?.asLong(),
        )
        return if (xmux == XhttpXmux()) null else xmux
    }

    private fun JsonElement.asLooseText(): String? {
        val primitive = this as? JsonPrimitive ?: vpnFail(VpnError.XhttpInvalid)
        return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonElement.asRangeText(): String? = when (this) {
        is JsonObject -> {
            val from = (this["from"] ?: this["From"])?.asLong()
            val to = (this["to"] ?: this["To"])?.asLong()
            when {
                from == null -> to?.toString()
                to == null || to == from -> from.toString()
                else -> "$from-$to"
            }
        }
        else -> asLooseText()
    }

    private fun JsonElement.asLooseBoolean(): Boolean? {
        val primitive = this as? JsonPrimitive ?: vpnFail(VpnError.XhttpInvalid)
        primitive.booleanOrNull?.let { return it }
        return when (primitive.content.lowercase()) {
            "1", "true" -> true
            "0", "false" -> false
            else -> vpnFail(VpnError.XhttpInvalid)
        }
    }

    private fun JsonElement.asInt(): Int? = asLong()?.toInt()

    private fun JsonElement.asLong(): Long? {
        val primitive = this as? JsonPrimitive ?: vpnFail(VpnError.XhttpInvalid)
        if (primitive.isString && primitive.content.isBlank()) return null
        primitive.longOrNull?.let { return it }
        return primitive.content.toLongOrNull() ?: vpnFail(VpnError.XhttpInvalid)
    }

    private fun JsonElement.asStringMap(): Map<String, String>? {
        val objectNode = this as? JsonObject ?: vpnFail(VpnError.XhttpInvalid)
        if (objectNode.isEmpty()) return null
        return objectNode.mapNotNull { (name, value) ->
            val text = when (value) {
                is JsonPrimitive -> value.content
                is JsonArray -> value.joinToString(",") { element ->
                    (element as? JsonPrimitive)?.content ?: vpnFail(VpnError.XhttpInvalid)
                }
                else -> vpnFail(VpnError.XhttpInvalid)
            }
            if (text.isEmpty()) null else name to text
        }.toMap().ifEmpty { null }
    }

    private fun JsonElement.asAlpn(): List<String> = when (this) {
        is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { text -> text.isNotEmpty() } }
        is JsonPrimitive -> content.split(',', ';').mapNotNull { it.trim().takeIf { text -> text.isNotEmpty() } }
        else -> vpnFail(VpnError.XhttpInvalid)
    }

}
