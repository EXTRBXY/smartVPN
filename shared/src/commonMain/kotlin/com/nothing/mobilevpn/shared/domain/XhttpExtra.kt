package com.nothing.mobilecore.shared.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Клиентские поля `extra` из ссылки XHTTP (имена как у Xray).
 * В конфиг sing-box их переводит компилятор; сырой JSON ссылки в хранилище не пишется.
 */
@Serializable
data class XhttpExtra(
    val headers: Map<String, String>? = null,
    val xPaddingBytes: String? = null,
    val xPaddingObfsMode: Boolean? = null,
    val xPaddingKey: String? = null,
    val xPaddingHeader: String? = null,
    val xPaddingPlacement: String? = null,
    val xPaddingMethod: String? = null,
    val uplinkHTTPMethod: String? = null,
    val sessionPlacement: String? = null,
    val sessionKey: String? = null,
    val seqPlacement: String? = null,
    val seqKey: String? = null,
    val uplinkDataPlacement: String? = null,
    val uplinkDataKey: String? = null,
    val uplinkChunkSize: String? = null,
    val noGRPCHeader: Boolean? = null,
    val scMaxEachPostBytes: String? = null,
    val scMinPostsIntervalMs: String? = null,
    val xmux: XhttpXmux? = null,
    val sessionIdTable: String? = null,
    val sessionIdLength: String? = null,
    val congestionController: String? = null,
    val cwnd: Int? = null,
    val download: XhttpDownload? = null,
)

/** Вторая нога XHTTP (`download`). Повторно download не вкладывается. */
@Serializable
data class XhttpDownload(
    val server: String? = null,
    val serverPort: Int? = null,
    val detour: String? = null,
    val security: VlessSecurity = VlessSecurity.NONE,
    val sni: String? = null,
    val alpn: List<String> = emptyList(),
    val fingerprint: String? = null,
    val insecure: Boolean = false,
    val realityPublicKey: String? = null,
    val realityShortId: String? = null,
    val realityMlkem: Boolean = false,
    val stream: XhttpExtra? = null,
)

@Serializable
data class XhttpXmux(
    val maxConcurrency: String? = null,
    val maxConnections: String? = null,
    val cMaxReuseTimes: String? = null,
    val hMaxRequestTimes: String? = null,
    val hMaxReusableSecs: String? = null,
    val hKeepAlivePeriod: Long? = null,
) {
    /** Пустой xmux ядро само заполняет этими тремя полями. Любое записанное поле отключает остальные. */
    companion object {
        fun coreDefaults(): XhttpXmux = XhttpXmux(
            maxConnections = "3",
            hMaxRequestTimes = "600-900",
            hMaxReusableSecs = "1800-3000",
        )
    }
}

/** Пустой или нулевой лимит запросов на соединение: nginx рвёт HTTP/2 после 1000. */
fun XhttpXmux.requestsUnlimited(): Boolean {
    val value = hMaxRequestTimes?.trim().orEmpty()
    if (value.isEmpty() || value == "0") return true
    val upper = value.substringAfter('-', value).toLongOrNull() ?: return false
    return upper == 0L
}

private val xhttpCanonicalJson = Json {
    encodeDefaults = false
    explicitNulls = false
}

/** Стабильная JSON-строка для ссылки и для ключа id. Порядок полей — порядок свойств модели. */
fun XhttpExtra.canonicalJson(): String = xhttpCanonicalJson.encodeToString(XhttpExtra.serializer(), this)
