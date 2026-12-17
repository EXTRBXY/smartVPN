package com.nothing.mobilecore.platform.subscriptions

import com.nothing.mobilecore.platform.storage.StoredVault
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.application.SubscriptionList
import kotlinx.serialization.Serializable

@Serializable
internal data class StoredSubscription(
    val id: String,
    val url: String,
    val metadata: SubscriptionMetadata = SubscriptionMetadata(),
    val lastSuccessAt: Long = 0,
    val lastAttemptAt: Long = 0,
    val lastErrorCode: String? = null,
    val skipped: Int = 0,
) {
    // Значения панели лежат в хранилище и могут меняться после успешного запроса.
    fun nextAttemptAt(): Long {
        val interval = metadata.intervalHours
            .coerceIn(1, Long.MAX_VALUE / SubscriptionMetadata.MILLIS_PER_HOUR) *
            SubscriptionMetadata.MILLIS_PER_HOUR
        val last = if (lastErrorCode == null) lastSuccessAt else lastAttemptAt
        val delay = if (lastErrorCode == null) interval else RETRY_MILLIS
        return last.coerceAtLeast(0).coerceAtMost(Long.MAX_VALUE - delay) + delay
    }

    companion object {
        const val RETRY_MILLIS = 60 * 60 * 1000L
    }
}

internal fun StoredVault.replaceSubscription(
    subscription: StoredSubscription,
    list: SubscriptionList,
    protectedIds: Set<String>,
): StoredVault {
    val old = profiles.filter { it.subscriptionId == subscription.id }.associateBy(VlessProfile::id)
    val updated = list.profiles.map { profile ->
        val id = "${subscription.id}-${profile.id}"
        val previous = old[id]
        profile.copy(
            id = id,
            subscriptionId = subscription.id,
            favorite = previous?.favorite ?: false,
            sortOrder = previous?.sortOrder ?: 0,
        )
    }
    val updatedIds = updated.mapTo(hashSetOf(), VlessProfile::id)
    val removedIds = old.keys - updatedIds
    // При частичном повреждении нельзя отличить сломанную ссылку от удалённой.
    ensure(!list.damaged || removedIds.isEmpty()) { VpnError.SubscriptionContent }
    ensure(removedIds.none { it in protectedIds }) { VpnError.SubscriptionRequiresDisconnect }

    val first = profiles.indexOfFirst { it.subscriptionId == subscription.id }.takeIf { it >= 0 } ?: profiles.size
    val merged = profiles.take(first) + updated + profiles.drop(first).filterNot { it.subscriptionId == subscription.id }
    return copy(
        subscriptions = subscriptions.replaceById(subscription),
        profiles = merged,
        activeProfileId = activeProfileId.takeUnless { it in removedIds },
    )
}

internal fun List<StoredSubscription>.replaceById(subscription: StoredSubscription): List<StoredSubscription> =
    if (any { it.id == subscription.id }) map { if (it.id == subscription.id) subscription else it }
    else this + subscription

internal fun StoredVault.removeSubscription(id: String, protectedIds: Set<String>): StoredVault {
    val removedIds = profiles.filter { it.subscriptionId == id }.mapTo(hashSetOf(), VlessProfile::id)
    ensure(removedIds.none { it in protectedIds }) { VpnError.SubscriptionRequiresDisconnect }
    return copy(
        subscriptions = subscriptions.filterNot { it.id == id },
        profiles = profiles.filterNot { it.subscriptionId == id },
        activeProfileId = activeProfileId.takeUnless { it in removedIds },
    )
}
