package com.nothing.mobilecore.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nothing.mobilecore.platform.AppPreferences
import com.nothing.mobilecore.platform.AutomationSettings
import com.nothing.mobilecore.platform.WifiInfoProvider
import com.nothing.mobilecore.platform.update.AppUpdateController
import com.nothing.mobilecore.platform.update.UpdateBusy
import com.nothing.mobilecore.platform.update.UpdateDownloadProgress
import com.nothing.mobilecore.shared.application.ProfileRepositoryPort
import com.nothing.mobilecore.shared.application.VpnSessionController
import com.nothing.mobilecore.shared.domain.AppRelease
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import com.nothing.mobilecore.shared.domain.VpnSessionState
import com.nothing.mobilecore.shared.domain.bypassDomainsFromInput
import com.nothing.mobilecore.shared.domain.validate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** `preferences` / `wifiInfo` / `updates` равны null только в юнит-тесте сохранения доменов. */
class SettingsViewModel(
    private val profiles: ProfileRepositoryPort,
    private val preferences: AppPreferences?,
    private val wifiInfo: WifiInfoProvider?,
    private val updates: AppUpdateController?,
    private val versionName: String,
    private val controller: VpnSessionController,
) : ViewModel() {

    val availableUpdate: StateFlow<AppRelease?> = updates?.available ?: MutableStateFlow(null)
    val updateBusy: StateFlow<UpdateBusy> = updates?.busy ?: MutableStateFlow(UpdateBusy.IDLE)
    val updateInstallReady: StateFlow<Boolean> = updates?.installReady ?: MutableStateFlow(false)
    val updateDownloadProgress: StateFlow<UpdateDownloadProgress?> = updates?.downloadProgress ?: MutableStateFlow(null)

    private val _policy = MutableStateFlow<TunnelPolicy?>(null)
    val policy: StateFlow<TunnelPolicy?> = _policy.asStateFlow()

    private val _bypassSaving = MutableStateFlow(false)
    val bypassSaving: StateFlow<Boolean> = _bypassSaving.asStateFlow()

    val session: StateFlow<VpnSessionState> = controller.state

    init {
        viewModelScope.launch {
            profiles.observeTunnelPolicy().collect { _policy.value = it }
        }
    }

    fun appVersion(): String = versionName
    fun checkForUpdate() {
        updates?.checkNow()
    }
    fun prepareUpdateInstall() {
        updates?.prepareInstall()
    }

    fun automationSettings(): AutomationSettings = preferences!!.automation()
    fun currentWifiName(): String? = wifiInfo?.currentSsid()

    fun setAutoStart(enabled: Boolean) = preferences!!.setAutoStart(enabled)

    /**
     * Один переключатель «Восстанавливать соединение» управляет двумя настройками: переподключением
     * автоматизации после потери сети/сбоя проверки и повторами при подключении
     * (`singleConnectAttempt = !enabled`). Связь осознанная и живёт только здесь.
     */
    fun setAutoReconnect(enabled: Boolean) {
        preferences!!.setAutoReconnect(enabled)
        viewModelScope.launch {
            val policy = profiles.getTunnelPolicy()
            profiles.setTunnelPolicy(policy.copy(singleConnectAttempt = !enabled))
        }
    }

    fun setConnectOnUntrustedWifi(enabled: Boolean) = preferences!!.setConnectOnUntrustedWifi(enabled)
    fun setPeriodicHealthCheck(enabled: Boolean) = preferences!!.setPeriodicHealthCheck(enabled)
    fun setTrustedWifiNames(names: Set<String>) = preferences!!.setTrustedWifiNames(names)

    /**
     * Пишет только [TunnelPolicy.bypassDomains]. Туннель сам не перезапускается:
     * экран предлагает переподключение, если сессия уже [VpnSessionState.Connected].
     */
    fun saveBypassDomains(lines: List<String>, onResult: (Result<List<String>>) -> Unit) {
        if (_bypassSaving.value) return
        _bypassSaving.value = true
        viewModelScope.launch {
            try {
                val result = runCatching {
                    val normalized = bypassDomainsFromInput(lines)
                    val updated = profiles.getTunnelPolicy().copy(bypassDomains = normalized)
                    updated.validate().getOrThrow()
                    profiles.setTunnelPolicy(updated)
                    _policy.value = updated
                    normalized
                }
                onResult(result)
            } finally {
                _bypassSaving.value = false
            }
        }
    }

    /** Новые домены применяются при подключении: переподключаем, если VPN уже работает. */
    fun reconnect() {
        viewModelScope.launch {
            controller.disconnectSuspend()
            controller.connectSuspend()
        }
    }
}
