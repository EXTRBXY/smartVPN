package com.nothing.mobilecore.shared.domain

/**
 * Проверка XHTTP перед сохранением и перед компиляцией.
 * Допустимые значения совпадают с разбором транспорта в sing-box, где есть `type: xhttp`
 * (режимы, placement, ненулевой `x_padding_bytes`).
 */
object XhttpPolicy {
    /** Ядро отвергает нулевой padding и подставляет этот диапазон, если поле уже задано. */
    const val DEFAULT_PADDING = "100-1000"
    const val DEFAULT_PATH = "/"

    private const val MAX_TEXT = 1024
    private const val MAX_HEADERS = 32

    private val range = Regex("""^(\d{1,9})(?:-(\d{1,9}))?$""")
    private val headerName = Regex("""^[!#$%&'*+.^_`|~0-9A-Za-z-]+$""")

    private val paddingPlacements = setOf("cookie", "header", "query", "queryInHeader")
    private val paddingMethods = setOf("repeat-x", "tokenish")
    private val sessionPlacements = setOf("path", "cookie", "header", "query")
    private val uplinkPlacements = setOf("auto", "body", "header", "cookie")
    private val sessionTables = setOf(
        "ALPHABET", "Alphabet", "BASE36", "Base62", "HEX", "alphabet", "base36", "hex", "number",
    )

    fun requireValid(profile: VlessProfile) {
        if (profile.type != VlessTransport.XHTTP) return
        ensureText(profile.xhttpPath, ProfileCheck.XhttpPath)
        ensureText(profile.xhttpHost, ProfileCheck.XhttpHost)
        profile.xhttpExtra?.let { requireValid(it, profile.xhttpMode, tagged = true) }
    }

    private fun requireValid(extra: XhttpExtra, mode: XhttpMode, tagged: Boolean) {
        val pad = if (tagged) ProfileCheck.XhttpPadding else null
        ensureHeaders(extra.headers)
        extra.xPaddingBytes?.let { padding ->
            ensure(validRange(padding) && !zeroRange(padding), pad) { VpnError.XhttpInvalid }
        }
        ensureRange(extra.uplinkChunkSize, null)
        ensureRange(extra.scMaxEachPostBytes, null)
        ensureRange(extra.scMinPostsIntervalMs, null)
        ensureText(extra.xPaddingKey, pad)
        ensureText(extra.xPaddingHeader, pad)
        ensureText(extra.sessionKey, null)
        ensureText(extra.seqKey, null)
        ensureText(extra.uplinkDataKey, null)
        extra.xPaddingPlacement?.let { ensure(it in paddingPlacements) { VpnError.XhttpInvalid } }
        extra.xPaddingMethod?.let { ensure(it in paddingMethods) { VpnError.XhttpInvalid } }
        extra.sessionPlacement?.let { ensure(it in sessionPlacements) { VpnError.XhttpInvalid } }
        extra.seqPlacement?.let { ensure(it in sessionPlacements) { VpnError.XhttpInvalid } }
        extra.uplinkDataPlacement?.let { placement ->
            ensure(placement in uplinkPlacements) { VpnError.XhttpInvalid }
            if (placement == "header" || placement == "cookie") {
                ensure(mode == XhttpMode.PACKET_UP) { VpnError.XhttpInvalid }
            }
        }
        extra.uplinkHTTPMethod?.let { method ->
            ensureText(method, null)
            if (method.equals("GET", ignoreCase = true)) {
                ensure(mode == XhttpMode.PACKET_UP) { VpnError.XhttpInvalid }
            }
        }
        extra.congestionController?.let { name ->
            ensure(name in ProfilePolicy.congestion) { VpnError.XhttpInvalid }
        }
        extra.cwnd?.let { ensure(it >= 0) { VpnError.XhttpInvalid } }
        extra.sessionIdTable?.let { table ->
            ensureText(table, null)
            ensure(extra.sessionIdLength != null && validRange(extra.sessionIdLength) && !zeroRange(extra.sessionIdLength)) {
                VpnError.XhttpInvalid
            }
            if (table !in sessionTables) {
                ensure(table.isNotEmpty() && table.all { it.code < 0x80 }) { VpnError.XhttpInvalid }
            }
        }
        extra.xmux?.let { requireValid(it, tagged) }
        val download = extra.download?.takeIf { it.hasContent() }
        if (download != null) {
            ensure(mode != XhttpMode.STREAM_ONE, if (tagged) ProfileCheck.DownloadBlocked else null) { VpnError.XhttpInvalid }
            requireDownload(download, mode, tagged)
        }
    }

    private fun requireDownload(download: XhttpDownload, mode: XhttpMode, tagged: Boolean) {
        fun field(check: ProfileCheck) = if (tagged) check else null
        download.serverPort?.let { ensure(it in 1..65535, field(ProfileCheck.DownloadPort)) { VpnError.XhttpInvalid } }
        ensureText(download.server, field(ProfileCheck.DownloadServer))
        ensureText(download.sni, field(ProfileCheck.DownloadSni))
        ensureText(download.detour, field(ProfileCheck.DownloadDetour))
        download.fingerprint?.let {
            ensure(it.lowercase() in ProfilePolicy.fingerprints, field(ProfileCheck.DownloadFingerprint)) { VpnError.XhttpInvalid }
        }
        if (download.security == VlessSecurity.REALITY) {
            ensure(RealityKey.isValidPublicKey(download.realityPublicKey), field(ProfileCheck.DownloadKey)) { VpnError.XhttpInvalid }
            download.realityShortId?.takeIf { it.isNotEmpty() }?.let { sid ->
                ensure(RealityKey.isValidShortId(sid), field(ProfileCheck.DownloadShortId)) { VpnError.XhttpInvalid }
            }
        }
        download.stream?.let { stream ->
            ensure(stream.download == null) { VpnError.XhttpInvalid }
            requireValid(stream, mode, tagged = false)
        }
    }

    private fun requireValid(xmux: XhttpXmux, tagged: Boolean) {
        fun field(check: ProfileCheck) = if (tagged) check else null
        ensureRange(xmux.maxConcurrency, field(ProfileCheck.XmuxConcurrency))
        ensureRange(xmux.maxConnections, field(ProfileCheck.XmuxConnections))
        ensureRange(xmux.cMaxReuseTimes, field(ProfileCheck.XmuxReuse))
        ensureRange(xmux.hMaxRequestTimes, field(ProfileCheck.XmuxRequests))
        ensureRange(xmux.hMaxReusableSecs, field(ProfileCheck.XmuxReusable))
        if (xmux.maxConcurrency != null && !zeroRange(xmux.maxConcurrency) &&
            xmux.maxConnections != null && !zeroRange(xmux.maxConnections)
        ) {
            vpnFail(
                VpnError.XhttpInvalid,
                field(ProfileCheck.XmuxConnections),
                if (tagged) setOf(ProfileCheck.XmuxConcurrency, ProfileCheck.XmuxConnections) else emptySet(),
            )
        }
    }

    private fun ensureRange(value: String?, field: ProfileCheck?) {
        if (value != null) ensure(validRange(value), field) { VpnError.XhttpInvalid }
    }

    private fun ensureText(value: String?, field: ProfileCheck?) {
        if (value == null) return
        ensure(value.length <= MAX_TEXT && value.none { it.isISOControl() }, field) { VpnError.XhttpInvalid }
    }

    private fun ensureHeaders(headers: Map<String, String>?) {
        if (headers == null) return
        ensure(headers.size <= MAX_HEADERS) { VpnError.XhttpInvalid }
        for ((name, value) in headers) {
            ensure(headerName.matches(name)) { VpnError.XhttpInvalid }
            ensure(!name.equals("Host", ignoreCase = true)) { VpnError.XhttpInvalid }
            ensureText(value, null)
        }
    }

    private fun validRange(value: String): Boolean {
        val match = range.matchEntire(value) ?: return false
        val from = match.groupValues[1].toLong()
        val to = match.groupValues[2].toLongOrNull() ?: return true
        return from <= to
    }

    private fun zeroRange(value: String): Boolean {
        val match = range.matchEntire(value) ?: return false
        val from = match.groupValues[1].toLong()
        val to = match.groupValues[2].toLongOrNull() ?: from
        return from <= 0 || to <= 0
    }
}
