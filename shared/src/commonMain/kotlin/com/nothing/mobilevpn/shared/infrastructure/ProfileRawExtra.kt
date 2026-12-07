package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.canonicalJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/** Сырой JSON extra XHTTP в именах Xray, которые понимает парсер. */
object ProfileRawExtra {
    private val pretty = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val compact = Json { ignoreUnknownKeys = true }

    fun show(profile: VlessProfile): String {
        val merged = linkedMapOf<String, JsonElement>()
        profile.xhttpExtra?.let { extra ->
            val encoded = compact.parseToJsonElement(extra.copy(download = null).canonicalJson()).jsonObject
            merged.putAll(encoded)
            extra.download?.let { merged["downloadSettings"] = it.toXrayJson() }
        }
        profile.retained
            .filter { it.path.startsWith("extra.") && it.path.count { char -> char == '.' } == 1 }
            .forEach { param ->
                val element = runCatching { compact.parseToJsonElement(param.value) }.getOrNull() ?: return@forEach
                merged.putIfAbsent(param.path.removePrefix("extra."), element)
            }
        if (merged.isEmpty()) return "{}"
        return pretty.encodeToString(JsonObject.serializer(), JsonObject(merged))
    }

    fun apply(profile: VlessProfile, raw: String): VlessProfile {
        val parsed = XhttpExtraParser.parse(raw.trim().ifEmpty { null })
        val mode = parsed.mode?.let { XhttpMode.parse(it) } ?: profile.xhttpMode
        return profile.copy(
            type = VlessTransport.XHTTP,
            xhttpMode = mode,
            xhttpExtra = parsed.extra,
            retained = profile.retained.filter { !it.path.startsWith("extra.") } + parsed.retained,
            conflicts = parsed.conflicts,
        )
    }

    private fun XhttpDownload.toXrayJson(): JsonObject = buildJsonObject {
        server?.let { put("address", JsonPrimitive(it)) }
        serverPort?.let { put("port", JsonPrimitive(it)) }
        detour?.let { put("detour", JsonPrimitive(it)) }
        if (security != VlessSecurity.NONE) put("security", JsonPrimitive(security.wire))
        sni?.let { put("sni", JsonPrimitive(it)) }
        fingerprint?.let { put("fp", JsonPrimitive(it)) }
        if (alpn.isNotEmpty()) {
            put("alpn", buildJsonArray { alpn.forEach { add(JsonPrimitive(it)) } })
        }
        realityPublicKey?.let { put("pbk", JsonPrimitive(it)) }
        realityShortId?.let { put("sid", JsonPrimitive(it)) }
        if (realityMlkem) put("support-x25519mlkem768", JsonPrimitive(true))
        if (insecure) put("insecure", JsonPrimitive(true))
        stream?.let { nested ->
            val settings = compact.parseToJsonElement(nested.copy(download = null).canonicalJson()).jsonObject
            if (settings.isNotEmpty()) put("xhttpSettings", settings)
        }
    }
}
