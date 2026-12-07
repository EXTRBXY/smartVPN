package com.nothing.mobilecore.shared.domain

import okio.ByteString.Companion.decodeBase64

/**
 * Смысловая проверка профиля перед сохранением и перед компиляцией.
 * Пустые необязательные поля остаются пустыми: ядро подставляет свои дефолты.
 */
object ProfilePolicy {
    val fingerprints = setOf(
        "chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized",
        "chrome_psk", "chrome_psk_shuffle", "chrome_padding_psk_shuffle", "chrome_pq", "chrome_pq_psk",
    )
    val tlsVersions = setOf("1.0", "1.1", "1.2", "1.3")
    val spoofMethods = setOf(
        "wrong-sequence", "wrong-checksum", "wrong-ack", "wrong-md5", "wrong-timestamp",
    )
    val muxProtocols = setOf("h2mux", "smux", "yamux")
    val visionFlow = "xtls-rprx-vision"
    val packetEncodings = setOf("", "xudp", "packetaddr")
    /** Совпадает с `VMessOutboundOptions.Security`, `option/vmess.go:21`. */
    val vmessSecurities = setOf(
        "auto", "none", "zero", "aes-128-cfb", "aes-128-gcm", "chacha20-poly1305",
    )
    /**
     * Совпадает с `ShadowsocksOutboundOptions.Method`, `option/shadowsocks.go:28`.
     * Входящий список в строке 6 короче и для клиента не используется.
     */
    val shadowsocksMethods = setOf(
        "none", "aes-128-gcm", "aes-192-gcm", "aes-256-gcm", "chacha20-ietf-poly1305",
        "xchacha20-ietf-poly1305", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305", "aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
        "aes-128-cfb", "aes-192-cfb", "aes-256-cfb", "rc4-md5", "chacha20-ietf", "xchacha20",
    )
    const val defaultShadowsocksMethod = "aes-256-gcm"
    val kcpHeaders = setOf("none", "srtp", "utp", "wechat-video", "dtls", "wireguard")
    val curves = setOf("P256", "P384", "P521", "X25519", "X25519MLKEM768")
    val congestion = setOf("bbr", "cubic", "reno")

    private val duration = Regex("""^\d+(\.\d+)?(ns|us|µs|ms|s|m|h)$""")
    private val encryptionBody = Regex(
        """^mlkem768x25519plus\.(native|xorpub|random)\.(0rtt|1rtt)(\.[A-Za-z0-9_-]+)+$""",
    )

    fun findIssue(profile: VlessProfile): ProfileIssue? =
        runCatching { requireValid(profile) }.exceptionOrNull()?.let { thrown ->
            val vpn = generateSequence(thrown) { it.cause }.filterIsInstance<VpnException>().firstOrNull()
            val fields = vpn?.fields?.takeIf { it.isNotEmpty() }
                ?: vpn?.field?.let { setOf(it) }
                ?: emptySet()
            ProfileIssue(vpn?.error ?: thrown.toVpnError(), vpn?.field ?: fields.firstOrNull(), fields)
        }

    fun findError(profile: VlessProfile): VpnError? = findIssue(profile)?.error

    fun requireValid(profile: VlessProfile) {
        ensure(profile.name.isNotBlank()) { VpnError.ProfileNameRequired }
        ensure(profile.host.isNotBlank()) { VpnError.ProfileHostRequired }
        ensure(profile.port in 1..65535) { VpnError.ProfilePortInvalid }
        when (profile.protocol) {
            ProxyProtocol.VLESS, ProxyProtocol.VMESS ->
                ensure(VlessUuid.isValid(profile.uuid)) { VpnError.ProfileUuidInvalid }
            ProxyProtocol.TROJAN, ProxyProtocol.SHADOWSOCKS ->
                ensure(!profile.password.isNullOrBlank()) { VpnError.ProfileSecretUnavailable }
        }
        if (profile.protocol == ProxyProtocol.SHADOWSOCKS) {
            ensure(profile.ssMethod in shadowsocksMethods, ProfileCheck.SsMethod) { VpnError.ProfileOptionsInvalid }
        }
        if (profile.protocol == ProxyProtocol.VMESS) {
            ensure(profile.vmessSecurity.lowercase() in vmessSecurities) { VpnError.ProfileOptionsInvalid }
            ensure(profile.alterId >= 0) { VpnError.ProfileOptionsInvalid }
        }
        if (profile.protocol == ProxyProtocol.VLESS) requireEncryption(profile.encryption)
        ensure(profile.hasCompleteRealityKeys()) { VpnError.ProfileRealityIncomplete }
        profile.realityShortId?.takeIf { it.isNotEmpty() }?.let { sid ->
            ensure(RealityKey.isValidShortId(sid)) { VpnError.ProfileRealityIncomplete }
        }
        requireTls(profile)
        requireTransport(profile)
        profile.packetEncoding?.let { encoding ->
            ensure(encoding in packetEncodings) { VpnError.ProfileOptionsInvalid }
        }
        profile.network.forEach { ensure(it == "tcp" || it == "udp") { VpnError.ProfileOptionsInvalid } }
        requireDuration(profile.connectTimeout, ProfileCheck.ConnectTimeout)
        profile.multiplex?.let { requireMux(it) }
        XhttpPolicy.requireValid(profile)
    }

    fun requireEncryption(value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.equals(VlessEncryption.NONE.wire, ignoreCase = true)) return
        ensure(encryptionBody.matches(trimmed)) { VpnError.ProfileEncryptionInvalid }
    }

    /** Полная строка `mlkem768x25519plus…`. Пустое и `none` сюда не входят. */
    fun isCompleteEncryption(value: String): Boolean = encryptionBody.matches(value.trim())

    private fun requireTls(profile: VlessProfile) {
        val extras = profile.tlsExtras
        profile.fingerprint?.takeIf { it.isNotEmpty() }?.let { fp ->
            ensure(fp.lowercase() in fingerprints, ProfileCheck.Fingerprint) { VpnError.ProfileOptionsInvalid }
        }
        extras.minVersion?.let { ensure(it in tlsVersions) { VpnError.ProfileOptionsInvalid } }
        extras.maxVersion?.let { ensure(it in tlsVersions) { VpnError.ProfileOptionsInvalid } }
        extras.spoofMethod?.let { ensure(it in spoofMethods) { VpnError.ProfileOptionsInvalid } }
        extras.curvePreferences.forEach { ensure(it in curves) { VpnError.ProfileOptionsInvalid } }
        requireDuration(extras.fragmentFallbackDelay)
        requireDuration(extras.handshakeTimeout)
        if (profile.security == VlessSecurity.REALITY) {
            ensure(extras.echConfig.isEmpty() && extras.echConfigPath.isNullOrBlank() && extras.echQueryServerName.isNullOrBlank()) {
                VpnError.ProfileOptionsInvalid
            }
            ensure(extras.spoof.isNullOrBlank() && extras.spoofMethod.isNullOrBlank()) { VpnError.ProfileOptionsInvalid }
        }
        if (profile.type == VlessTransport.QUIC) {
            ensure(profile.security != VlessSecurity.NONE) { VpnError.ProfileOptionsInvalid }
        }
    }

    private fun requireTransport(profile: VlessProfile) {
        val extras = profile.transportExtras
        requireDuration(extras.idleTimeout)
        requireDuration(extras.pingTimeout)
        extras.kcpHeader?.let { ensure(it in kcpHeaders, ProfileCheck.KcpHeader) { VpnError.ProfileOptionsInvalid } }
        if (profile.protocol == ProxyProtocol.SHADOWSOCKS) {
            ensure(profile.type == VlessTransport.TCP && profile.security == VlessSecurity.NONE) {
                VpnError.ProfileOptionsInvalid
            }
        }
    }

    private fun requireMux(mux: MultiplexOptions) {
        mux.protocol?.let { ensure(it in muxProtocols, ProfileCheck.Mux) { VpnError.ProfileOptionsInvalid } }
        mux.maxConnections?.let { ensure(it >= 0, ProfileCheck.Mux) { VpnError.ProfileOptionsInvalid } }
        mux.minStreams?.let { ensure(it >= 0, ProfileCheck.Mux) { VpnError.ProfileOptionsInvalid } }
        mux.maxStreams?.let { ensure(it >= 0, ProfileCheck.Mux) { VpnError.ProfileOptionsInvalid } }
        mux.brutalUpMbps?.let { ensure(it >= 0, ProfileCheck.Mux) { VpnError.ProfileOptionsInvalid } }
        mux.brutalDownMbps?.let { ensure(it >= 0, ProfileCheck.Mux) { VpnError.ProfileOptionsInvalid } }
    }

    private fun requireDuration(value: String?, field: ProfileCheck? = null) {
        if (value.isNullOrBlank()) return
        ensure(duration.matches(value.trim()), field) { VpnError.ProfileOptionsInvalid }
    }
}

data class ProfileIssue(
    val error: VpnError,
    val field: ProfileCheck?,
    val fields: Set<ProfileCheck> = field?.let { setOf(it) } ?: emptySet(),
)

object RealityKey {
    fun isValidPublicKey(value: String?): Boolean {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val bytes = decodeRaw(raw) ?: return false
        return bytes.size == 32
    }

    fun isValidShortId(value: String): Boolean {
        if (value.length > 16 || value.length % 2 != 0) return false
        return value.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
    }

    private fun decodeRaw(value: String): ByteArray? {
        val normalized = buildString(value.length + 2) {
            value.forEach { char ->
                append(
                    when (char) {
                        '-' -> '+'
                        '_' -> '/'
                        else -> char
                    },
                )
            }
            when (length % 4) {
                2 -> append("==")
                3 -> append('=')
            }
        }
        if (normalized.length % 4 == 1) return null
        return normalized.decodeBase64()?.toByteArray()
    }
}
