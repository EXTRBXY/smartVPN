package com.nothing.mobilecore.shared.domain

import kotlinx.serialization.Serializable

/** Параметр ссылки, который ядро не исполняет. Показывается в редакторе и возвращается в ссылку. */
@Serializable
data class RetainedParam(
    val path: String,
    val value: String,
    val reason: RetainedReason = RetainedReason.UNKNOWN,
)

/**
 * Поля TLS, которых не было в плоском профиле. SNI, ALPN, fingerprint и ключи Reality
 * остаются на [VlessProfile], чтобы старый JSON читался без миграции.
 */
@Serializable
data class TlsExtras(
    val insecure: Boolean = false,
    val disableSni: Boolean = false,
    val minVersion: String? = null,
    val maxVersion: String? = null,
    val cipherSuites: List<String> = emptyList(),
    val curvePreferences: List<String> = emptyList(),
    val certificate: List<String> = emptyList(),
    val certificatePath: String? = null,
    val certificatePins: List<String> = emptyList(),
    val clientCertificate: List<String> = emptyList(),
    val clientCertificatePath: String? = null,
    val clientKey: List<String> = emptyList(),
    val clientKeyPath: String? = null,
    val fragment: Boolean = false,
    val fragmentFallbackDelay: String? = null,
    val recordFragment: Boolean = false,
    val spoof: String? = null,
    val spoofMethod: String? = null,
    val handshakeTimeout: String? = null,
    val echConfig: List<String> = emptyList(),
    val echConfigPath: String? = null,
    val echQueryServerName: String? = null,
    val realityMlkem: Boolean = false,
)

/** Поля транспорта сверх path/host/serviceName, которые уже лежат на профиле. */
@Serializable
data class TransportExtras(
    val wsEarlyData: Long? = null,
    val wsEarlyDataHeader: String? = null,
    val httpHosts: List<String> = emptyList(),
    val httpMethod: String? = null,
    val httpHeaders: Map<String, String> = emptyMap(),
    val idleTimeout: String? = null,
    val pingTimeout: String? = null,
    val grpcPermitWithoutStream: Boolean = false,
    val kcpMtu: Long? = null,
    val kcpTti: Long? = null,
    val kcpUplink: Long? = null,
    val kcpDownlink: Long? = null,
    val kcpCongestion: Boolean = false,
    val kcpReadBuffer: Long? = null,
    val kcpWriteBuffer: Long? = null,
    val kcpHeader: String? = null,
    val kcpSeed: String? = null,
)

/** Multiplex sing-box. `null` у профиля — блок в JSON не пишется, ядро оставляет mux выключенным. */
@Serializable
data class MultiplexOptions(
    val enabled: Boolean = false,
    val protocol: String? = null,
    val maxConnections: Int? = null,
    val minStreams: Int? = null,
    val maxStreams: Int? = null,
    val padding: Boolean = false,
    val brutalEnabled: Boolean = false,
    val brutalUpMbps: Int? = null,
    val brutalDownMbps: Int? = null,
)

fun MultiplexOptions.isEffective(): Boolean =
    enabled || !protocol.isNullOrBlank() || maxConnections != null || minStreams != null ||
        maxStreams != null || padding || brutalEnabled || brutalUpMbps != null || brutalDownMbps != null
