package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.SubscriptionMetadata
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata.Companion.DEFAULT_INTERVAL_HOURS
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata.Companion.MILLIS_PER_HOUR
import okio.ByteString.Companion.decodeBase64

/** Разбирает только известные метаданные. Ошибочные поля не влияют на список узлов. */
object SubscriptionHeaders {
    fun parse(host: String, headers: Map<String, String>): SubscriptionMetadata {
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        val title = header("Profile-Title")?.trim()?.takeIf { it.length <= 2048 }?.let {
            if (it.startsWith("base64:", ignoreCase = true)) {
                it.substringAfter(':').trim().decodeBase64()?.let { bytes ->
                    runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
                }
            } else {
                it
            }
        }
        val safeTitle = title?.filterNot {
            it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' ||
                it in '\u200E'..'\u200F' || it == '\u061C' || it == '\u2028' || it == '\u2029'
        }?.trim()?.take(80)?.let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
            ?.trim()?.takeUnless { it.isBlank() || "://" in it } ?: host

        val interval = header("Profile-Update-Interval")?.trim()?.toLongOrNull()
            ?.takeIf { it in 1..Long.MAX_VALUE / MILLIS_PER_HOUR } ?: DEFAULT_INTERVAL_HOURS

        val userInfo = header("Subscription-Userinfo").orEmpty().split(';').mapNotNull { item ->
            val key = item.substringBefore('=').trim().lowercase()
            val value = item.substringAfter('=', "").trim().toLongOrNull()?.takeIf { it >= 0 }
            value?.let { key to it }
        }.toMap()
        return SubscriptionMetadata(
            title = safeTitle,
            intervalHours = interval,
            uploadBytes = userInfo["upload"],
            downloadBytes = userInfo["download"],
            totalBytes = userInfo["total"],
            expiresAtSeconds = userInfo["expire"]?.takeIf { it <= Long.MAX_VALUE / 1_000 },
        )
    }
}
