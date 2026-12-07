package com.nothing.mobilecore.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nothing.mobilecore.shared.application.ConnectivityProbePort
import com.nothing.mobilecore.shared.application.ProfileRepositoryPort
import com.nothing.mobilecore.shared.application.ProfileService
import com.nothing.mobilecore.shared.domain.VlessProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProfileEditViewModel(
    private val profileService: ProfileService,
    profiles: ProfileRepositoryPort,
    private val probe: ConnectivityProbePort,
) : ViewModel() {

    val profileList: StateFlow<List<VlessProfile>> = profiles.observeProfiles().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    private val draftState = MutableStateFlow<VlessProfile?>(null)
    val draft: StateFlow<VlessProfile?> = draftState
    var originHost: String = ""
        private set

    fun load(profile: VlessProfile) {
        if (draftState.value?.id == profile.id) return
        draftState.value = profile
        originHost = profile.host
    }

    fun noteHost(host: String) {
        originHost = host
    }

    fun edit(transform: (VlessProfile) -> VlessProfile) {
        draftState.value = draftState.value?.let(transform)
    }

    fun updateProfile(profileId: String, draft: VlessProfile, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(profileService.update(profileId, draft)) }
    }

    fun deleteProfile(profileId: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(profileService.delete(profileId)) }
    }

    /** Время TCP-соединения с host:port из формы; не проверка VLESS/Reality. */
    suspend fun testServerEndpoint(host: String, port: Int): Result<Long> = probe.tcpConnectLatency(host, port)
}
