package com.nothing.mobilecore.shared.domain

import kotlinx.serialization.Serializable

@Serializable
data class VlessProfile(
    val id: String,
    val name: String,
    val uuid: String,
    val host: String,
    val port: Int,
    val protocol: ProxyProtocol = ProxyProtocol.VLESS,
    val type: VlessTransport = VlessTransport.TCP,
    val security: VlessSecurity = VlessSecurity.TLS,
    /** `none` или строка `mlkem768x25519plus…`, которую принимает ядро. */
    val encryption: String = VlessEncryption.NONE.wire,
    val sni: String? = null,
    val alpn: List<String> = emptyList(),
    val fingerprint: String? = null,
    val flow: String? = null,
    val realityPublicKey: String? = null,
    val realityShortId: String? = null,
    val wsPath: String? = null,
    val wsHost: String? = null,
    val grpcServiceName: String? = null,
    val xhttpPath: String? = null,
    val xhttpHost: String? = null,
    val xhttpMode: XhttpMode = XhttpMode.AUTO,
    val xhttpExtra: XhttpExtra? = null,
    val extraQuery: Map<String, String> = emptyMap(),
    val favorite: Boolean = false,
    val sortOrder: Int = 0,
    /** Пароль Trojan или Shadowsocks. */
    val password: String? = null,
    /** Метод Shadowsocks (`2022-blake3-aes-128-gcm` и остальные из ядра). */
    val ssMethod: String? = null,
    val plugin: String? = null,
    val pluginOptions: String? = null,
    val udpOverTcp: Boolean = false,
    /** Шифр VMess (`auto`, `aes-128-gcm`, …), не путать с [security] TLS. */
    val vmessSecurity: String = "auto",
    val alterId: Int = 0,
    val globalPadding: Boolean = false,
    val authenticatedLength: Boolean = false,
    /**
     * `null` — поле не пишется, ядро выбирает xudp.
     * Пустая строка — кодирование выключено. Иначе `xudp` или `packetaddr`.
     */
    val packetEncoding: String? = null,
    /** Пустой список — ядро слушает tcp и udp. */
    val network: List<String> = emptyList(),
    val tcpFastOpen: Boolean = false,
    val connectTimeout: String? = null,
    val tlsExtras: TlsExtras = TlsExtras(),
    val transportExtras: TransportExtras = TransportExtras(),
    val multiplex: MultiplexOptions? = null,
    /** Исходная ссылка импорта. Пусто — экспорт собирается из модели. */
    val sourceLink: String? = null,
    val retained: List<RetainedParam> = emptyList(),
    /** Заметки о приоритете query/extra. Секретов не содержат. */
    val conflicts: List<String> = emptyList(),
    val subscriptionId: String? = null,
)

/** UUID VLESS: версии 1–8 (RFC 9562). Единая проверка для парсера ссылок и формы редактирования. */
object VlessUuid {
    private val regex =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$")

    fun isValid(value: String): Boolean = regex.matches(value)
}

/** Для Reality нужен public key на 32 байта. Пустой short id ядро принимает. */
fun VlessProfile.hasCompleteRealityKeys(): Boolean =
    security != VlessSecurity.REALITY || RealityKey.isValidPublicKey(realityPublicKey)

/** Host заголовка транспорта, если он есть у выбранного типа. */
fun VlessProfile.transportHost(): String? = when (type) {
    VlessTransport.WS, VlessTransport.HTTPUPGRADE -> wsHost
    VlessTransport.XHTTP -> xhttpHost
    VlessTransport.HTTP -> transportExtras.httpHosts.firstOrNull() ?: wsHost
    else -> null
}

fun VlessProfile.withTransportHost(value: String): VlessProfile = when (type) {
    VlessTransport.WS, VlessTransport.HTTPUPGRADE -> copy(wsHost = value)
    VlessTransport.XHTTP -> copy(xhttpHost = value)
    VlessTransport.HTTP -> copy(transportExtras = transportExtras.copy(httpHosts = listOf(value)))
    else -> this
}
