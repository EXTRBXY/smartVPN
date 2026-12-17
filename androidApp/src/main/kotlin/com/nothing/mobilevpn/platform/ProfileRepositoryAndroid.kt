package com.nothing.mobilecore.platform

import com.nothing.mobilecore.platform.storage.VaultStore
import com.nothing.mobilecore.shared.application.ProfileRepositoryPort
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Профили, активный профиль и политика туннеля — в зашифрованном [VaultStore] (вместе с
 * секретами). Чтения не пишут; изменения сначала атомарно записываются, ошибка записи
 * пробрасывается вызывающему. Все методы ждут загрузки хранилища при старте процесса.
 */
internal class ProfileRepositoryAndroid(
    private val store: VaultStore,
) : ProfileRepositoryPort {

    override fun observeProfiles(): Flow<List<VlessProfile>> = flow {
        store.awaitReady()
        emitAll(store.state.map { it.profiles }.distinctUntilChanged())
    }

    override suspend fun listProfiles(): List<VlessProfile> {
        store.awaitReady()
        return store.state.value.profiles
    }

    override suspend fun upsert(profile: VlessProfile) {
        store.update { vault ->
            val index = vault.profiles.indexOfFirst { it.id == profile.id }
            ensure(profile.subscriptionId == null && vault.profiles.getOrNull(index)?.subscriptionId == null) {
                VpnError.SubscriptionManaged
            }
            val updated = if (index >= 0) {
                vault.profiles.toMutableList().also { it[index] = profile }
            } else {
                vault.profiles + profile
            }
            vault.copy(profiles = updated)
        }
    }

    override suspend fun delete(profileId: String) {
        store.update { vault ->
            ensure(vault.profiles.none { it.id == profileId && it.subscriptionId != null }) { VpnError.SubscriptionManaged }
            vault.copy(
                profiles = vault.profiles.filterNot { it.id == profileId },
                activeProfileId = vault.activeProfileId.takeUnless { it == profileId },
            )
        }
    }

    override suspend fun getActiveProfileId(): String? {
        store.awaitReady()
        return store.state.value.activeProfileId
    }

    fun observeActiveProfileId(): Flow<String?> = flow {
        store.awaitReady()
        emitAll(store.state.map { it.activeProfileId }.distinctUntilChanged())
    }

    override suspend fun readActiveProfile(onRead: (VlessProfile) -> Unit): VlessProfile = store.read { vault ->
        val id = vault.activeProfileId ?: vpnFail(VpnError.NoActiveProfile)
        (vault.profiles.find { it.id == id } ?: vpnFail(VpnError.ProfileNotFound)).also(onRead)
    }

    override suspend fun setActiveProfileId(id: String?) {
        store.update { vault ->
            ensure(id == null || vault.profiles.any { it.id == id }) { VpnError.ProfileNotFound }
            vault.copy(activeProfileId = id)
        }
    }

    suspend fun setFavorite(id: String, favorite: Boolean) {
        store.update { vault ->
            ensure(vault.profiles.any { it.id == id }) { VpnError.ProfileNotFound }
            vault.copy(profiles = vault.profiles.map { if (it.id == id) it.copy(favorite = favorite) else it })
        }
    }

    suspend fun duplicate(id: String, copyName: (String) -> String) {
        val copyId = UUID.randomUUID().toString()
        store.update { vault ->
            val original = vault.profiles.find { it.id == id } ?: vpnFail(VpnError.ProfileNotFound)
            val copy = original.copy(
                id = copyId, name = copyName(original.name), favorite = false, subscriptionId = null,
            )
            vault.copy(profiles = vault.profiles + copy)
        }
    }

    override suspend fun getTunnelPolicy(): TunnelPolicy {
        store.awaitReady()
        return store.state.value.policy
    }

    override fun observeTunnelPolicy(): Flow<TunnelPolicy> = flow {
        store.awaitReady()
        emitAll(store.state.map { it.policy }.distinctUntilChanged())
    }

    override suspend fun setTunnelPolicy(policy: TunnelPolicy) {
        store.update { it.copy(policy = policy) }
    }
}
