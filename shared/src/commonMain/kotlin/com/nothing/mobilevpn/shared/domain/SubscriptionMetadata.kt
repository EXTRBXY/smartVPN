package com.nothing.mobilecore.shared.domain

import kotlinx.serialization.Serializable

@Serializable
data class SubscriptionMetadata(
    val title: String = "",
    val intervalHours: Long = DEFAULT_INTERVAL_HOURS,
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expiresAtSeconds: Long? = null,
) {
    companion object {
        const val DEFAULT_INTERVAL_HOURS = 12L
        const val MILLIS_PER_HOUR = 3_600_000L
    }
}
