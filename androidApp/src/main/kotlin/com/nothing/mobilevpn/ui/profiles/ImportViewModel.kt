package com.nothing.mobilecore.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nothing.mobilecore.platform.subscriptions.SubscriptionImportResult
import com.nothing.mobilecore.platform.subscriptions.SubscriptionService
import com.nothing.mobilecore.platform.subscriptions.subscriptionUrl
import com.nothing.mobilecore.platform.subscriptions.trimSubscriptionInput
import com.nothing.mobilecore.shared.application.ProfileService
import com.nothing.mobilecore.shared.domain.VlessProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ImportViewModel internal constructor(
    private val profileService: ProfileService,
    private val subscriptions: SubscriptionService,
) : ViewModel() {

    private val _importInProgress = MutableStateFlow(false)
    val importInProgress: StateFlow<Boolean> = _importInProgress.asStateFlow()

    private var qrUrl: String? = null
    private val mutableQrHost = MutableStateFlow<String?>(null)
    val qrHost: StateFlow<String?> = mutableQrHost.asStateFlow()

    internal fun isSubscriptionInput(input: String): Boolean {
        val scheme = trimSubscriptionInput(input).substringBefore(':')
        return scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true)
    }

    internal fun previewSubscriptionHost(input: String): String? = subscriptionUrl(input)?.host

    internal fun stageQrSubscription(input: String): Boolean {
        val host = previewSubscriptionHost(input) ?: return false
        if (_importInProgress.value) return true
        qrUrl = input
        mutableQrHost.value = host
        return true
    }

    internal fun dismissQrSubscription() {
        if (_importInProgress.value) return
        qrUrl = null
        mutableQrHost.value = null
    }

    internal fun confirmQrSubscription(onResult: (Result<SubscriptionImportResult>) -> Unit) {
        val input = qrUrl ?: return
        addSubscription(input) { result ->
            qrUrl = null
            mutableQrHost.value = null
            onResult(result)
        }
    }

    internal fun addSubscription(input: String, onResult: (Result<SubscriptionImportResult>) -> Unit) {
        if (_importInProgress.value) return
        _importInProgress.value = true
        viewModelScope.launch {
            try {
                onResult(subscriptions.add(input))
            } finally {
                _importInProgress.value = false
            }
        }
    }

    /** Импорт одиночной ссылки из поля ввода без смены активного профиля. */
    fun importLink(link: String, onResult: (Result<VlessProfile>) -> Unit) {
        if (_importInProgress.value) return
        _importInProgress.value = true
        viewModelScope.launch {
            try {
                onResult(profileService.importLink(link, activate = false))
            } finally {
                _importInProgress.value = false
            }
        }
    }

    /** Импорт из QR-кода: профиль сохраняется и сразу становится активным. */
    fun importAndActivate(link: String, onResult: (Result<VlessProfile>) -> Unit) {
        viewModelScope.launch { onResult(profileService.importLink(link, activate = true)) }
    }
}
