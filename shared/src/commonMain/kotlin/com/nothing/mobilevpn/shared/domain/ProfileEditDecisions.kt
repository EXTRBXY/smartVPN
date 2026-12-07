package com.nothing.mobilecore.shared.domain

/** Что предложить обновить, когда адрес сервера сменился, а SNI или Host транспорта совпадали со старым. */
data class HostSync(
    val sni: Boolean,
    val transportHost: Boolean,
) {
    val any: Boolean get() = sni || transportHost
}

object ProfileEditDecisions {
    fun hostSync(previousHost: String, sni: String?, transportHost: String?): HostSync {
        val previous = previousHost.trim()
        if (previous.isEmpty()) return HostSync(sni = false, transportHost = false)
        return HostSync(
            sni = sni?.trim() == previous,
            transportHost = transportHost?.trim() == previous,
        )
    }

    fun tlsOffDropsSettings(profile: VlessProfile): Boolean =
        !profile.sni.isNullOrBlank() ||
            profile.alpn.isNotEmpty() ||
            !profile.fingerprint.isNullOrBlank() ||
            !profile.realityPublicKey.isNullOrBlank() ||
            !profile.realityShortId.isNullOrBlank() ||
            profile.tlsExtras.insecure ||
            profile.tlsExtras.fragment ||
            profile.tlsExtras.recordFragment ||
            profile.tlsExtras.echConfig.isNotEmpty() ||
            profile.tlsExtras.realityMlkem

    fun muxClearsFlow(muxEnabled: Boolean, flow: String?): Boolean =
        muxEnabled && !flow.isNullOrBlank()

    /** Shadowsocks в этой сборке только TCP без TLS. */
    fun shadowsocksDropsTransport(profile: VlessProfile): Boolean =
        profile.type != VlessTransport.TCP || profile.security != VlessSecurity.NONE

    fun forShadowsocks(profile: VlessProfile): VlessProfile = profile.copy(
        protocol = ProxyProtocol.SHADOWSOCKS,
        type = VlessTransport.TCP,
        security = VlessSecurity.NONE,
        ssMethod = profile.ssMethod?.takeIf { it in ProfilePolicy.shadowsocksMethods }
            ?: ProfilePolicy.defaultShadowsocksMethod,
    )

    /** Порт из текста поля. Нечисло и выход за 1…65535 кнопку проверки не включают. */
    fun serverCheckPort(text: String): Int? =
        text.trim().toIntOrNull()?.takeIf { it in 1..65535 }

    fun rawJsonLocksFields(rawOpen: Boolean, type: VlessTransport): Boolean =
        rawOpen && type == VlessTransport.XHTTP

    /**
     * Свой текст шифрования пишется в модель только если он полный.
     * Обрывок `mlkem768x25519plus.` не подставляется.
     */
    fun appliedEncryption(custom: Boolean, typed: String, current: String): String {
        if (!custom) return VlessEncryption.NONE.wire
        val trimmed = typed.trim()
        return if (ProfilePolicy.isCompleteEncryption(trimmed)) trimmed else current.ifBlank { VlessEncryption.NONE.wire }
    }

    /** Download снимается, когда не заполнено ни одно его поле. Иначе правка одного поля остальные не трогает. */
    fun clearedDownload(download: XhttpDownload): XhttpDownload? =
        download.takeIf { it.hasContent() }

    fun formSource(profile: VlessProfile): FormSource = FormSource(
        port = profile.port,
        downloadPort = profile.xhttpExtra?.download?.serverPort,
        downloadPresent = profile.xhttpExtra?.download != null,
        kcpMtu = profile.transportExtras.kcpMtu,
        kcpTti = profile.transportExtras.kcpTti,
        keepAlive = profile.xhttpExtra?.xmux?.hKeepAlivePeriod,
        xmuxPresent = profile.xhttpExtra?.xmux != null,
        encryption = profile.encryption,
    )

    fun resyncForm(texts: FormTexts, previous: FormSource, next: FormSource): FormTexts {
        fun text(changed: Boolean, current: String, value: Any?): String =
            if (changed) value?.toString().orEmpty() else current
        val encryptionChanged = previous.encryption != next.encryption
        val custom = next.encryption.isNotBlank() && !next.encryption.equals(VlessEncryption.NONE.wire, ignoreCase = true)
        return texts.copy(
            port = text(previous.port != next.port, texts.port, next.port),
            downloadPort = text(
                previous.downloadPort != next.downloadPort || previous.downloadPresent != next.downloadPresent,
                texts.downloadPort,
                next.downloadPort,
            ),
            kcpMtu = text(previous.kcpMtu != next.kcpMtu, texts.kcpMtu, next.kcpMtu),
            kcpTti = text(previous.kcpTti != next.kcpTti, texts.kcpTti, next.kcpTti),
            keepAlive = text(
                previous.keepAlive != next.keepAlive || previous.xmuxPresent != next.xmuxPresent,
                texts.keepAlive,
                next.keepAlive,
            ),
            encryption = if (encryptionChanged) if (custom) next.encryption else "" else texts.encryption,
            encryptionCustom = if (encryptionChanged) custom else texts.encryptionCustom,
        )
    }
}

fun XhttpDownload.hasContent(): Boolean =
    !server.isNullOrBlank() || serverPort != null || !detour.isNullOrBlank() ||
        security != VlessSecurity.NONE || !sni.isNullOrBlank() || alpn.isNotEmpty() ||
        !fingerprint.isNullOrBlank() || insecure || !realityPublicKey.isNullOrBlank() ||
        !realityShortId.isNullOrBlank() || realityMlkem || stream != null

/** Пустой download не сохраняется: форма могла открыть его, не заполнив ни одного поля. */
fun XhttpExtra.withoutEmptyDownload(): XhttpExtra {
    val kept = download?.takeIf { it.hasContent() }
    return if (kept === download) this else copy(download = kept)
}

/**
 * Снимок полей модели, у которых в форме свой текст. Сравнение снимков решает, переписывать ли
 * текст: правка самого поля меняет снимок и получает канонический вид, а незаконченный ввод
 * при том же снимке остаётся. Появление и снятие download/xmux сбрасывает их текст даже если
 * число осталось null.
 */
data class FormSource(
    val port: Int,
    val downloadPort: Int?,
    val downloadPresent: Boolean,
    val kcpMtu: Long?,
    val kcpTti: Long?,
    val keepAlive: Long?,
    val xmuxPresent: Boolean,
    val encryption: String,
)

data class FormTexts(
    val port: String,
    val downloadPort: String,
    val kcpMtu: String,
    val kcpTti: String,
    val keepAlive: String,
    val encryption: String,
    val encryptionCustom: Boolean,
)

