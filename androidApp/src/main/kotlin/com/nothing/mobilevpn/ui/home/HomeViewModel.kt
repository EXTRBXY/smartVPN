package com.nothing.mobilecore.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nothing.mobilecore.platform.AppPreferences
import com.nothing.mobilecore.platform.TunnelStats
import com.nothing.mobilecore.platform.TunnelStatsMonitor
import com.nothing.mobilecore.shared.application.ConnectivityProbePort
import com.nothing.mobilecore.platform.ProfileRepositoryAndroid
import com.nothing.mobilecore.platform.subscriptions.SubscriptionGroup
import com.nothing.mobilecore.platform.subscriptions.SubscriptionImportResult
import com.nothing.mobilecore.platform.subscriptions.SubscriptionService
import com.nothing.mobilecore.shared.application.VpnSessionController
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import com.nothing.mobilecore.shared.domain.TunnelStatus
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnSessionState
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.shared.infrastructure.VlessLinkFormatter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class HomeViewModel internal constructor(
    private val controller: VpnSessionController,
    private val profiles: ProfileRepositoryAndroid,
    private val preferences: AppPreferences,
    private val probe: ConnectivityProbePort,
    statsMonitor: TunnelStatsMonitor,
    private val subscriptions: SubscriptionService,
) : ViewModel() {

    // Напрямую, без stateIn с начальным Disconnected: иначе при открытии экрана во время
    // активного туннеля на мгновение мелькало «Отключено».
    val sessionState: StateFlow<VpnSessionState> = controller.state
    val tunnelStatus: StateFlow<TunnelStatus> = controller.tunnelStatus
    val lastError: StateFlow<VpnError?> = controller.lastError
    val tunnelStats: StateFlow<TunnelStats> = statsMonitor.stats

    val profileList: StateFlow<List<VlessProfile>> = profiles.observeProfiles().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val activeProfileId: StateFlow<String?> = profiles.observeActiveProfileId().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), null,
    )

    internal val subscriptionGroups: StateFlow<List<SubscriptionGroup>> = subscriptions.observeGroups().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList(),
    )
    private val latencyPermits = Semaphore(6)

    internal fun refreshSubscription(id: String, onResult: (Result<SubscriptionImportResult>) -> Unit) {
        viewModelScope.launch { onResult(subscriptions.refresh(id)) }
    }

    internal fun removeSubscription(id: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(subscriptions.remove(id)) }
    }

    fun connect() {
        preferences.connectionRequested = true
        controller.connect()
    }

    fun disconnect() {
        preferences.connectionRequested = false
        viewModelScope.launch { controller.disconnectSuspend() }
    }

    fun setActiveProfile(id: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(runCatching { profiles.setActiveProfileId(id) }) }
    }

    fun switchActiveProfileAndReconnect(id: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val result = runCatching {
                subscriptions.withProfileReserved(id) {
                    controller.disconnectSuspend().getOrThrow()
                    profiles.setActiveProfileId(id)
                    preferences.connectionRequested = true
                    controller.connectSuspend().getOrThrow()
                }
            }
            onResult(result)
        }
    }

    /** Текущая политика — для карточки «Маршрутизация»; null, пока хранилище не загрузилось. */
    val policy: StateFlow<TunnelPolicy?> = profiles.observeTunnelPolicy().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        null,
    )

    /** Время TCP-соединения с сервером профиля; не проверка VLESS/Reality. */
    suspend fun testProfileLatency(profileId: String): Result<Long> = runCatching {
        val profile = findProfile(profileId)
        latencyPermits.withPermit { probe.tcpConnectLatency(profile.host, profile.port).getOrThrow() }
    }

    suspend fun findFastestProfile(): Result<Pair<String, Long>> = runCatching {
        coroutineScope {
            profiles.listProfiles().map { profile ->
                async {
                    latencyPermits.withPermit {
                        probe.tcpConnectLatency(profile.host, profile.port).getOrNull()?.let { profile.id to it }
                    }
                }
            }.awaitAll().filterNotNull().minByOrNull { it.second } ?: vpnFail(VpnError.NoReachableProfile)
        }
    }

    suspend fun exportProfile(profileId: String): Result<String> = runCatching {
        VlessLinkFormatter.format(findProfile(profileId))
    }

    /** [copyName] строит имя копии из имени исходного профиля (текст — из ресурсов UI). */
    fun duplicateProfile(profileId: String, copyName: (String) -> String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            onResult(runCatching { profiles.duplicate(profileId, copyName) })
        }
    }

    fun setProfileFavorite(profileId: String, favorite: Boolean, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(runCatching { profiles.setFavorite(profileId, favorite) }) }
    }

    private suspend fun findProfile(profileId: String): VlessProfile =
        profiles.listProfiles().firstOrNull { it.id == profileId } ?: vpnFail(VpnError.ProfileNotFound)
}
