package com.nothing.mobilecore.platform.subscriptions

import com.nothing.mobilecore.platform.storage.StoredVault
import com.nothing.mobilecore.platform.storage.VaultStore
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnException
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.shared.infrastructure.SubscriptionHeaders
import com.nothing.mobilecore.shared.application.SubscriptionListParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.util.UUID

/** Данные для UI. Адрес подписки в состояние экрана не передаётся. */
internal data class SubscriptionGroup(
    val id: String,
    val metadata: SubscriptionMetadata,
    val lastSuccessAt: Long,
    val error: VpnError?,
    val accepted: Int,
    val skipped: Int,
    val updating: Boolean,
)

internal data class SubscriptionImportResult(val accepted: Int, val skipped: Int)

internal class SubscriptionService(
    private val store: VaultStore,
    private val fetcher: SubscriptionFetcher,
    private val isTunnelBusy: () -> Boolean,
    private val busyProfileId: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val fetchingUrls = mutableSetOf<HttpUrl>()
    private val updatingIds = MutableStateFlow<Set<String>>(emptySet())
    private val pendingSelections = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val writeErrors = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun observeGroups(): Flow<List<SubscriptionGroup>> = flow {
        store.awaitReady()
        emitAll(combine(store.state, updatingIds, writeErrors) { vault, updating, errors ->
            val counts = vault.profiles.groupingBy { it.subscriptionId }.eachCount()
            vault.subscriptions.map { sub ->
                SubscriptionGroup(
                    id = sub.id,
                    metadata = sub.metadata,
                    lastSuccessAt = sub.lastSuccessAt,
                    error = if (sub.id in errors) VpnError.SubscriptionStorage else VpnError.fromCode(sub.lastErrorCode),
                    accepted = counts[sub.id] ?: 0,
                    skipped = sub.skipped,
                    updating = sub.id in updating,
                )
            }
        })
    }

    suspend fun add(input: String): Result<SubscriptionImportResult> = resultOf {
        val url = subscriptionUrl(input) ?: vpnFail(VpnError.SubscriptionUrl)
        store.awaitReady()
        val sub = StoredSubscription(id = UUID.randomUUID().toString(), url = url.toString())
        sync(sub, url, add = true)
    }

    suspend fun refresh(id: String): Result<SubscriptionImportResult> = resultOf {
        val sub = find(id)
        val url = subscriptionUrl(sub.url) ?: vpnFail(VpnError.SubscriptionUrl)
        sync(sub, url, add = false)
    }

    suspend fun refreshDue() {
        store.awaitReady()
        for (sub in store.state.value.subscriptions) {
            if (!isDue(sub)) continue
            val url = subscriptionUrl(sub.url) ?: continue
            resultOf { sync(sub, url, add = false, onlyIfDue = true) }
        }
    }

    /** Проверяет цель переключения до отключения и защищает её до запуска VPN. */
    suspend fun <T> withProfileReserved(id: String, block: suspend () -> T): T {
        store.read { vault ->
            ensure(vault.profiles.any { it.id == id }) { VpnError.ProfileNotFound }
            pendingSelections.update { it + (id to ((it[id] ?: 0) + 1)) }
        }
        try {
            return block()
        } finally {
            pendingSelections.update {
                val count = it.getValue(id)
                if (count == 1) it - id else it + (id to (count - 1))
            }
        }
    }

    private fun isDue(sub: StoredSubscription): Boolean {
        val now = clock()
        val failure = writeErrors.value[sub.id]
        return now >= sub.nextAttemptAt() && (failure == null || now - failure >= StoredSubscription.RETRY_MILLIS)
    }

    suspend fun remove(id: String): Result<Unit> = resultOf {
        change { vault ->
            ensure(vault.subscriptions.any { it.id == id }) { VpnError.SubscriptionMissing }
            vault.removeSubscription(id, protectedIds(vault))
        }
        writeErrors.update { it - id }
    }

    private suspend fun sync(
        sub: StoredSubscription,
        url: HttpUrl,
        add: Boolean,
        onlyIfDue: Boolean = false,
    ): SubscriptionImportResult {
        lock.withLock {
            val vault = store.state.value
            checkCurrent(vault, sub, add)
            if (onlyIfDue) {
                val current = vault.subscriptions.first { it.id == sub.id }
                if (!isDue(current)) {
                    return SubscriptionImportResult(vault.profiles.count { it.subscriptionId == sub.id }, current.skipped)
                }
            }
            ensure(fetchingUrls.add(url)) { VpnError.SubscriptionInProgress }
            updatingIds.update { it + sub.id }
        }
        try {
            val response = fetcher.fetch(url)
            val (list, metadata) = withContext(Dispatchers.Default) {
                SubscriptionListParser.parse(response.body) to SubscriptionHeaders.parse(url.host, response.headers)
            }
            val now = clock()
            change { vault ->
                checkCurrent(vault, sub, add)
                vault.replaceSubscription(
                    subscription = sub.copy(
                        metadata = metadata,
                        lastSuccessAt = now,
                        lastAttemptAt = now,
                        lastErrorCode = null,
                        skipped = list.skipped,
                    ),
                    list = list,
                    protectedIds = protectedIds(vault),
                )
            }
            writeErrors.update { it - sub.id }
            return SubscriptionImportResult(list.profiles.size, list.skipped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = (e as? VpnException)?.error ?: VpnError.SubscriptionNetwork
            if (!add) saveError(sub.id, error)
            vpnFail(error)
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    fetchingUrls.remove(url)
                    updatingIds.update { it - sub.id }
                }
            }
        }
    }

    private suspend fun saveError(id: String, error: VpnError) {
        val now = clock()
        try {
            change { vault ->
                val current = vault.subscriptions.firstOrNull { it.id == id } ?: return@change vault
                vault.copy(subscriptions = vault.subscriptions.replaceById(
                    current.copy(lastErrorCode = error.code, lastAttemptAt = now),
                ))
            }
            writeErrors.update { it - id }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (store.state.value.subscriptions.any { it.id == id }) writeErrors.update { it + (id to now) }
        }
    }

    private suspend fun change(transform: (StoredVault) -> StoredVault) {
        try {
            store.update(transform)
        } catch (e: CancellationException) {
            throw e
        } catch (e: VpnException) {
            throw e
        } catch (_: Exception) {
            vpnFail(VpnError.SubscriptionStorage)
        }
    }

    private fun checkCurrent(vault: StoredVault, sub: StoredSubscription, add: Boolean) {
        if (add) {
            ensure(vault.subscriptions.none { it.url == sub.url }) { VpnError.SubscriptionDuplicate }
        } else {
            ensure(vault.subscriptions.any { it.id == sub.id }) { VpnError.SubscriptionMissing }
        }
    }

    private fun protectedIds(vault: StoredVault): Set<String> {
        val pending = pendingSelections.value.keys
        return if (isTunnelBusy()) pending + setOfNotNull(vault.activeProfileId, busyProfileId()) else pending
    }

    private suspend fun find(id: String): StoredSubscription {
        store.awaitReady()
        return store.state.value.subscriptions.firstOrNull { it.id == id } ?: vpnFail(VpnError.SubscriptionMissing)
    }

    private suspend fun <T> resultOf(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: VpnException) {
        Result.failure(e)
    }
}
