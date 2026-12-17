package com.nothing.mobilecore.shared.application
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.shared.infrastructure.ShareLinkParser
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8

data class SubscriptionList(
    val profiles: List<VlessProfile>,
    val skipped: Int,
    val damaged: Boolean,
)

/** Подписка содержит только share-ссылки, возможно в одном внешнем слое Base64. */
object SubscriptionListParser {
    const val MAX_BODY_BYTES = 2 * 1024 * 1024
    const val MAX_LINE_BYTES = 64 * 1024
    const val MAX_NODES = 500
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val base64 = Regex("[A-Za-z0-9+/_=-]+")
    private val yamlKey = Regex("^[a-zA-Z0-9_.-]+:(\\s|$)")

    fun parse(body: ByteArray): SubscriptionList {
        ensure(body.size <= MAX_BODY_BYTES) { VpnError.SubscriptionLimit }
        val text = decodeUtf8(body).removePrefix("\uFEFF")
        val compact = if (':' !in text) text.filterNot { it in " \t\r\n" } else ""
        val decoded = if (base64.matches(compact)) {
            compact.decodeBase64()?.let { decodeUtf8(it.toByteArray()).removePrefix("\uFEFF") }
                ?: vpnFail(VpnError.SubscriptionContent)
        } else {
            text
        }
        val firstRecord = decoded.lineSequence().map(String::trim)
            .firstOrNull { it.isNotEmpty() && !it.startsWith('#') }.orEmpty()
        val looksStructured = firstRecord.firstOrNull() in listOf('<', '{', '[') ||
            firstRecord.startsWith("---") || firstRecord.startsWith("%YAML") ||
            (yamlKey.containsMatchIn(firstRecord) && !ShareLinkParser.isSupported(firstRecord))
        ensure(!looksStructured) { VpnError.SubscriptionContent }
        val profiles = linkedMapOf<String, VlessProfile>()
        var skipped = 0
        var nodes = 0
        var damaged = false
        for (rawLine in decoded.lineSequence()) {
            ensure(rawLine.encodeToByteArray().size <= MAX_LINE_BYTES) { VpnError.SubscriptionLimit }
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#')) continue

            if (!scheme.containsMatchIn(line)) {
                damaged = true
                skipped++
                continue
            }
            ensure(++nodes <= MAX_NODES) { VpnError.SubscriptionLimit }
            if (!ShareLinkParser.isSupported(line)) {
                skipped++
                continue
            }
            val profile = ProfileService.parseImportedProfile(line).getOrNull()
            if (profile == null) {
                damaged = true
                skipped++
                continue
            }
            val key = connectionKey(profile)
            if (key in profiles) skipped++ else profiles[key] = profile.copy(id = key)
        }
        ensure(profiles.isNotEmpty()) { VpnError.SubscriptionContent }
        return SubscriptionList(profiles.values.toList(), skipped, damaged)
    }

    private fun connectionKey(profile: VlessProfile): String =
        Json.encodeToString(VlessProfile.serializer(), profile.copy(
            id = "", name = "", sourceLink = null, retained = emptyList(),
            extraQuery = emptyMap(), conflicts = emptyList(),
        )).encodeUtf8().sha256().hex()

    private fun decodeUtf8(bytes: ByteArray): String = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: IllegalArgumentException) {
        vpnFail(VpnError.SubscriptionContent)
    } catch (_: CharacterCodingException) {
        vpnFail(VpnError.SubscriptionContent)
    }
}
