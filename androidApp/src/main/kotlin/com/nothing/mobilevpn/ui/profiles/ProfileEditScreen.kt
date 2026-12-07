@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package com.nothing.mobilecore.ui.profiles

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nothing.mobilecore.R
import com.nothing.mobilecore.shared.domain.FormTexts
import com.nothing.mobilecore.shared.domain.HostSync
import com.nothing.mobilecore.shared.domain.MultiplexOptions
import com.nothing.mobilecore.shared.domain.ProfileCheck
import com.nothing.mobilecore.shared.domain.ProfileEditDecisions
import com.nothing.mobilecore.shared.domain.ProfileIssue
import com.nothing.mobilecore.shared.domain.ProfilePolicy
import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpXmux
import com.nothing.mobilecore.shared.domain.hasContent
import com.nothing.mobilecore.shared.domain.isEffective
import com.nothing.mobilecore.shared.domain.requestsUnlimited
import com.nothing.mobilecore.shared.domain.transportHost
import com.nothing.mobilecore.shared.domain.withTransportHost
import com.nothing.mobilecore.shared.infrastructure.ProfileRawExtra
import com.nothing.mobilecore.shared.infrastructure.VlessLinkFormatter
import com.nothing.mobilecore.ui.UserErrorText
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileEditRoute(
    vm: ProfileEditViewModel,
    profileId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val profiles by vm.profileList.collectAsState()
    val profile = profiles.find { it.id == profileId }
    if (profile == null) {
        MissingProfile(onBack)
        return
    }
    LaunchedEffect(profile.id) { vm.load(profile) }
    val draft = vm.draft.collectAsState().value ?: profile
    val scope = rememberCoroutineScope()
    var statusMessage by rememberSaveable(profileId) { mutableStateOf<String?>(null) }
    var statusIsError by rememberSaveable(profileId) { mutableStateOf(false) }
    var showDelete by rememberSaveable(profileId) { mutableStateOf(false) }
    var testing by rememberSaveable(profileId) { mutableStateOf(false) }
    var hostSync by remember(profileId) { mutableStateOf<HostSync?>(null) }
    var pendingHost by rememberSaveable(profileId) { mutableStateOf("") }
    var tlsOff by rememberSaveable(profileId) { mutableStateOf(false) }
    var rawOpen by rememberSaveable(profileId) { mutableStateOf(false) }
    var rawText by rememberSaveable(profileId) { mutableStateOf("") }
    var hostFocused by rememberSaveable(profileId) { mutableStateOf(false) }
    var portText by rememberSaveable(profileId) { mutableStateOf(profile.port.toString()) }
    var downloadPortText by rememberSaveable(profileId) {
        mutableStateOf(profile.xhttpExtra?.download?.serverPort?.toString().orEmpty())
    }
    var kcpMtuText by rememberSaveable(profileId) { mutableStateOf(profile.transportExtras.kcpMtu?.toString().orEmpty()) }
    var kcpTtiText by rememberSaveable(profileId) { mutableStateOf(profile.transportExtras.kcpTti?.toString().orEmpty()) }
    var keepAliveText by rememberSaveable(profileId) {
        mutableStateOf(profile.xhttpExtra?.xmux?.hKeepAlivePeriod?.toString().orEmpty())
    }
    val initialCustomEncryption = profile.encryption.isNotBlank() && !profile.encryption.equals("none", ignoreCase = true)
    var encryptionCustom by rememberSaveable(profileId) { mutableStateOf(initialCustomEncryption) }
    var encryptionText by rememberSaveable(profileId) { mutableStateOf(if (initialCustomEncryption) profile.encryption else "") }
    var confirmShadowsocks by rememberSaveable(profileId) { mutableStateOf(false) }
    var formSource by remember(profileId) { mutableStateOf(ProfileEditDecisions.formSource(profile)) }
    val nextSource = ProfileEditDecisions.formSource(draft)
    if (nextSource != formSource) {
        val synced = ProfileEditDecisions.resyncForm(
            FormTexts(portText, downloadPortText, kcpMtuText, kcpTtiText, keepAliveText, encryptionText, encryptionCustom),
            formSource,
            nextSource,
        )
        portText = synced.port
        downloadPortText = synced.downloadPort
        kcpMtuText = synced.kcpMtu
        kcpTtiText = synced.kcpTti
        keepAliveText = synced.keepAlive
        encryptionText = synced.encryption
        encryptionCustom = synced.encryptionCustom
        formSource = nextSource
    }
    val reveals = remember(profileId) { ProfileCheck.entries.associateWith { BringIntoViewRequester() } }
    var scrollTo by remember(profileId) { mutableStateOf<ProfileCheck?>(null) }
    val policyIssue = ProfilePolicy.findIssue(draft.copy(port = ProfileEditDecisions.serverCheckPort(portText) ?: 0))
    fun fieldError(check: ProfileCheck): String? {
        val typed = when (check) {
            ProfileCheck.Port ->
                if (ProfileEditDecisions.serverCheckPort(portText) == null) VpnError.ProfilePortInvalid else null
            ProfileCheck.DownloadPort ->
                if (optionalPortInvalid(downloadPortText)) VpnError.ProfilePortInvalid else null
            ProfileCheck.KcpMtu -> if (counterTextInvalid(kcpMtuText)) VpnError.ProfileOptionsInvalid else null
            ProfileCheck.KcpTti -> if (counterTextInvalid(kcpTtiText)) VpnError.ProfileOptionsInvalid else null
            ProfileCheck.XmuxKeepAlive -> if (counterTextInvalid(keepAliveText)) VpnError.ProfileOptionsInvalid else null
            ProfileCheck.Encryption ->
                if (encryptionCustom && !ProfilePolicy.isCompleteEncryption(encryptionText)) VpnError.ProfileEncryptionInvalid else null
            else -> null
        }
        if (typed != null) return UserErrorText.from(context, typed)
        val issue = policyIssue ?: return null
        if (check != issue.editField() && check !in issue.fields) return null
        return if (check == ProfileCheck.DownloadBlocked) {
            resources.getString(R.string.profile_download_stream_one)
        } else {
            UserErrorText.from(context, issue.error)
        }
    }
    val emptyChoice = stringResource(R.string.profile_choice_empty)
    val packetDefault = stringResource(R.string.profile_packet_default)
    val packetOff = stringResource(R.string.profile_packet_off)
    var transportOpen by rememberSaveable(profileId) { mutableStateOf(profile.type != VlessTransport.TCP) }
    var tlsOpen by rememberSaveable(profileId) {
        mutableStateOf(profile.security != VlessSecurity.TLS || ProfileEditDecisions.tlsOffDropsSettings(profile))
    }
    var muxOpen by rememberSaveable(profileId) { mutableStateOf(profile.multiplex?.isEffective() == true) }
    var advancedOpen by rememberSaveable(profileId) {
        mutableStateOf(profile.tcpFastOpen || profile.connectTimeout != null || !profile.sourceLink.isNullOrBlank())
    }
    fun revealIssue(message: String, check: ProfileCheck?) {
        statusIsError = true
        statusMessage = message
        when (check.editorSection()) {
            EditorSection.Transport -> transportOpen = true
            EditorSection.Tls -> tlsOpen = true
            EditorSection.Mux -> muxOpen = true
            EditorSection.Advanced -> advancedOpen = true
            null -> Unit
        }
        scrollTo = check
    }
    LaunchedEffect(scrollTo, transportOpen, tlsOpen, muxOpen, advancedOpen) {
        val check = scrollTo ?: return@LaunchedEffect
        reveals[check]?.bringIntoView()
        scrollTo = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.profile_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        CompositionLocalProvider(LocalFieldReveal provides reveals) {
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionTitle(R.string.profile_section_main)
            Field(R.string.profile_name, draft.name, error = fieldError(ProfileCheck.Name), reveal = ProfileCheck.Name) { value -> vm.edit { it.copy(name = value) } }
            Chips(R.string.profile_protocol, ProxyProtocol.entries, draft.protocol, { wire }) {
                val selected = this
                if (selected == ProxyProtocol.SHADOWSOCKS && ProfileEditDecisions.shadowsocksDropsTransport(draft)) {
                    confirmShadowsocks = true
                } else if (selected == ProxyProtocol.SHADOWSOCKS) {
                    vm.edit { ProfileEditDecisions.forShadowsocks(it) }
                } else {
                    vm.edit { it.copy(protocol = selected) }
                }
            }
            Field(
                R.string.profile_host,
                draft.host,
                error = fieldError(ProfileCheck.Host),
                reveal = ProfileCheck.Host,
                modifier = Modifier.onFocusChanged { focus ->
                    if (hostFocused && !focus.isFocused && draft.host.trim() != vm.originHost.trim()) {
                        val sync = ProfileEditDecisions.hostSync(vm.originHost, draft.sni, draft.transportHost())
                        if (sync.any) {
                            pendingHost = draft.host.trim()
                            hostSync = sync
                        }
                    }
                    hostFocused = focus.isFocused
                },
            ) { value -> vm.edit { it.copy(host = value) } }
            Field(R.string.profile_port, portText, error = fieldError(ProfileCheck.Port), reveal = ProfileCheck.Port) { value ->
                portText = value
                val port = value.toIntOrNull()
                if (port != null && port in 1..65535) vm.edit { it.copy(port = port) }
            }
            if (draft.protocol == ProxyProtocol.TROJAN || draft.protocol == ProxyProtocol.SHADOWSOCKS) {
                Field(R.string.profile_password, draft.password.orEmpty(), error = fieldError(ProfileCheck.Password), reveal = ProfileCheck.Password) { value ->
                    vm.edit { it.copy(password = value) }
                }
            }
            if (draft.protocol == ProxyProtocol.SHADOWSOCKS) {
                Choice(
                    R.string.profile_method,
                    ProfilePolicy.shadowsocksMethods.toList(),
                    draft.ssMethod.orEmpty(),
                    error = fieldError(ProfileCheck.SsMethod),
                    reveal = ProfileCheck.SsMethod,
                ) { value -> vm.edit { it.copy(ssMethod = value) } }
            }
            if (draft.protocol == ProxyProtocol.VLESS || draft.protocol == ProxyProtocol.VMESS) {
                Field(R.string.profile_uuid, draft.uuid, error = fieldError(ProfileCheck.Uuid), reveal = ProfileCheck.Uuid) { value -> vm.edit { it.copy(uuid = value) } }
            }
            if (draft.protocol == ProxyProtocol.VLESS) {
                val customLabel = stringResource(R.string.profile_encryption_custom)
                Chips(
                    R.string.profile_encryption,
                    listOf("none", "custom"),
                    if (encryptionCustom) "custom" else "none",
                    { if (this == "custom") customLabel else this },
                ) {
                    if (this == "none") {
                        encryptionCustom = false
                        encryptionText = ""
                        vm.edit { it.copy(encryption = ProfileEditDecisions.appliedEncryption(false, "", it.encryption)) }
                    } else {
                        encryptionCustom = true
                    }
                }
                if (encryptionCustom) {
                    Field(
                        R.string.profile_encryption,
                        encryptionText,
                        R.string.profile_encryption_hint,
                        error = fieldError(ProfileCheck.Encryption),
                        reveal = ProfileCheck.Encryption,
                    ) { value ->
                        encryptionText = value
                        val next = ProfileEditDecisions.appliedEncryption(true, value, draft.encryption)
                        if (ProfilePolicy.isCompleteEncryption(value)) vm.edit { it.copy(encryption = next) }
                    }
                }
                Chips(R.string.profile_flow, listOf("", ProfilePolicy.visionFlow), draft.flow.orEmpty(), {
                    ifEmpty { emptyChoice }
                }) { vm.edit { it.copy(flow = this.ifBlank { null }) } }
            }
            if (draft.protocol == ProxyProtocol.VMESS) {
                Chips(R.string.profile_vmess_security, ProfilePolicy.vmessSecurities.toList(), draft.vmessSecurity) {
                    vm.edit { it.copy(vmessSecurity = this) }
                }
            }
            if (draft.protocol != ProxyProtocol.SHADOWSOCKS) {
                Chips(
                    R.string.profile_packet,
                    listOf("default", "", "xudp", "packetaddr"),
                    draft.packetEncoding ?: "default",
                    {
                        when (this) {
                            "default" -> packetDefault
                            "" -> packetOff
                            else -> this
                        }
                    },
                ) {
                    vm.edit { it.copy(packetEncoding = when (this) {
                        "default" -> null
                        else -> this
                    }) }
                }
            }

            if (draft.protocol != ProxyProtocol.SHADOWSOCKS) {
                Section(R.string.profile_section_transport, transportOpen) { transportOpen = !transportOpen }
                if (transportOpen) {
                    Chips(R.string.profile_section_transport, VlessTransport.entries, draft.type, { wire }) { vm.edit { it.copy(type = this) } }
                    TransportFields(
                        draft,
                        rawOpen,
                        vm,
                        ::fieldError,
                        downloadPortText,
                        { downloadPortText = it },
                        kcpMtuText,
                        { kcpMtuText = it },
                        kcpTtiText,
                        { kcpTtiText = it },
                        keepAliveText,
                        { keepAliveText = it },
                    )
                }
            }

            if (draft.protocol != ProxyProtocol.SHADOWSOCKS) {
                Section(R.string.profile_section_tls, tlsOpen) { tlsOpen = !tlsOpen }
                if (tlsOpen) {
                Text(stringResource(R.string.profile_security), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    VlessSecurity.entries.forEach { option ->
                        FilterChip(
                            selected = draft.security == option,
                            onClick = {
                                if (option == VlessSecurity.NONE && draft.security != VlessSecurity.NONE &&
                                    ProfileEditDecisions.tlsOffDropsSettings(draft)
                                ) {
                                    tlsOff = true
                                } else {
                                    vm.edit { it.copy(security = option) }
                                }
                            },
                            label = { Text(option.wire) },
                        )
                    }
                }
                if (draft.security != VlessSecurity.NONE) {
                    TlsFields(draft, vm, fieldError(ProfileCheck.RealityKey), fieldError(ProfileCheck.Fingerprint))
                }
                }
            }

            Section(R.string.profile_section_mux, muxOpen) { muxOpen = !muxOpen }
            if (muxOpen) {
            val mux = draft.multiplex ?: MultiplexOptions()
            if (ProfileEditDecisions.muxClearsFlow(mux.enabled, draft.flow)) {
                Text(stringResource(R.string.profile_mux_hint), style = MaterialTheme.typography.bodySmall)
            }
            Toggle(R.string.profile_mux_enable, mux.enabled) { enabled ->
                vm.edit { it.copy(multiplex = mux.copy(enabled = enabled)) }
            }
            if (mux.enabled) {
                Chips(
                    R.string.profile_method,
                    listOf("") + ProfilePolicy.muxProtocols.toList(),
                    mux.protocol.orEmpty(),
                    { ifEmpty { emptyChoice } },
                    error = fieldError(ProfileCheck.Mux),
                    reveal = ProfileCheck.Mux,
                ) { vm.edit { it.copy(multiplex = mux.copy(protocol = this.ifBlank { null })) } }
            }
            }

            Section(R.string.profile_section_advanced, advancedOpen) { advancedOpen = !advancedOpen }
            if (advancedOpen) {
            Toggle(R.string.profile_tfo, draft.tcpFastOpen) { value -> vm.edit { it.copy(tcpFastOpen = value) } }
            Field(R.string.profile_timeout, draft.connectTimeout.orEmpty(), R.string.profile_timeout_hint, error = fieldError(ProfileCheck.ConnectTimeout), reveal = ProfileCheck.ConnectTimeout) { value ->
                vm.edit { it.copy(connectTimeout = value.ifBlank { null }) }
            }
            if (draft.type == VlessTransport.XHTTP) {
                Toggle(R.string.profile_raw_extra, rawOpen) { open ->
                    if (open) rawText = ProfileRawExtra.show(draft)
                    rawOpen = open
                }
                if (rawOpen) {
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                    )
                    Button(onClick = {
                        runCatching { ProfileRawExtra.apply(draft, rawText) }.fold(
                            onSuccess = { updated ->
                                vm.edit { updated }
                                rawOpen = false
                                statusIsError = false
                                statusMessage = resources.getString(R.string.save_success)
                            },
                            onFailure = {
                                statusIsError = true
                                statusMessage = UserErrorText.from(context, it)
                            },
                        )
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_raw_apply)) }
                }
            }
            draft.sourceLink?.takeIf { it.isNotBlank() }?.let { original ->
                Button(onClick = {
                    val copied = copy(context, original)
                    statusIsError = !copied
                    statusMessage = resources.getString(if (copied) R.string.profile_copied else R.string.profile_copy_failed)
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_source_copy)) }
            }
            Button(onClick = {
                val link = runCatching { VlessLinkFormatter.format(draft) }.getOrNull()
                val copied = link != null && copy(context, link)
                statusIsError = !copied
                statusMessage = resources.getString(if (copied) R.string.profile_copied else R.string.profile_copy_failed)
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_rebuild)) }
            }

            if (draft.retained.isNotEmpty() || draft.conflicts.isNotEmpty()) {
                SectionTitle(R.string.profile_section_retained)
                draft.conflicts.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                draft.retained.forEach { param ->
                    Text("${param.path} · ${param.reason.wire}", style = MaterialTheme.typography.bodySmall)
                }
            }

            statusMessage?.let {
                Text(it, color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            val checkedPort = ProfileEditDecisions.serverCheckPort(portText)
            if (checkedPort == null) {
                Text(stringResource(R.string.user_error_profile_port_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = {
                    val port = checkedPort ?: return@Button
                    testing = true
                    scope.launch {
                        vm.testServerEndpoint(draft.host, port).fold(
                            onSuccess = {
                                statusIsError = false
                                statusMessage = resources.getString(R.string.profile_server_reachable, it)
                            },
                            onFailure = {
                                statusIsError = true
                                statusMessage = resources.getString(R.string.profile_server_unreachable)
                            },
                        )
                        testing = false
                    }
                },
                enabled = !testing && checkedPort != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (testing) stringResource(R.string.status_checking) else stringResource(R.string.profile_check_server)) }
            Button(onClick = {
                val port = ProfileEditDecisions.serverCheckPort(portText)
                val blocked = listOf(
                    ProfileCheck.Port,
                    ProfileCheck.DownloadPort,
                    ProfileCheck.KcpMtu,
                    ProfileCheck.KcpTti,
                    ProfileCheck.XmuxKeepAlive,
                    ProfileCheck.Encryption,
                ).firstNotNullOfOrNull { check -> fieldError(check)?.let { check to it } }
                if (port == null || blocked != null) {
                    val (check, message) = blocked
                        ?: (ProfileCheck.Port to UserErrorText.from(context, VpnError.ProfilePortInvalid))
                    revealIssue(message, check)
                    return@Button
                }
                val issue = ProfilePolicy.findIssue(draft.copy(port = port))
                if (issue != null) {
                    val message = if (issue.editField() == ProfileCheck.DownloadBlocked ||
                        ProfileCheck.DownloadBlocked in issue.fields
                    ) {
                        resources.getString(R.string.profile_download_stream_one)
                    } else {
                        UserErrorText.from(context, issue.error)
                    }
                    revealIssue(message, issue.editField())
                    return@Button
                }
                val encryption = ProfileEditDecisions.appliedEncryption(encryptionCustom, encryptionText, draft.encryption)
                vm.updateProfile(profileId, draft.copy(port = port, encryption = encryption)) { result ->
                    if (result.isSuccess) {
                        statusIsError = false
                        statusMessage = resources.getString(R.string.save_success)
                        onBack()
                    } else {
                        statusIsError = true
                        statusMessage = UserErrorText.from(context, result.exceptionOrNull())
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
            Button(onClick = { showDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.profile_delete))
            }
        }
        }
    }

    hostSync?.let { sync ->
        AlertDialog(
            onDismissRequest = { hostSync = null },
            title = { Text(stringResource(R.string.profile_host_sync_title)) },
            text = { Text(stringResource(R.string.profile_host_sync_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.edit { current ->
                        var next = current
                        if (sync.sni) next = next.copy(sni = pendingHost)
                        if (sync.transportHost) next = next.withTransportHost(pendingHost)
                        next
                    }
                    vm.noteHost(pendingHost)
                    hostSync = null
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { hostSync = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    if (tlsOff) {
        AlertDialog(
            onDismissRequest = { tlsOff = false },
            title = { Text(stringResource(R.string.profile_tls_off_title)) },
            text = { Text(stringResource(R.string.profile_tls_off_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.edit { it.copy(security = VlessSecurity.NONE) }
                    tlsOff = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { tlsOff = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    if (confirmShadowsocks) {
        AlertDialog(
            onDismissRequest = { confirmShadowsocks = false },
            title = { Text(stringResource(R.string.profile_ss_title)) },
            text = { Text(stringResource(R.string.profile_ss_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.edit { ProfileEditDecisions.forShadowsocks(it) }
                    confirmShadowsocks = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmShadowsocks = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.profile_delete_title)) },
            text = { Text(stringResource(R.string.profile_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    vm.deleteProfile(profileId) { result ->
                        if (result.isSuccess) onBack() else {
                            statusIsError = true
                            statusMessage = UserErrorText.from(context, result.exceptionOrNull())
                        }
                    }
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun TransportFields(
    draft: VlessProfile,
    rawLocked: Boolean,
    vm: ProfileEditViewModel,
    fieldError: (ProfileCheck) -> String?,
    downloadPortText: String,
    onDownloadPort: (String) -> Unit,
    kcpMtuText: String,
    onKcpMtu: (String) -> Unit,
    kcpTtiText: String,
    onKcpTti: (String) -> Unit,
    keepAliveText: String,
    onKeepAlive: (String) -> Unit,
) {
    val locked = ProfileEditDecisions.rawJsonLocksFields(rawLocked, draft.type)
    when (draft.type) {
        VlessTransport.WS, VlessTransport.HTTPUPGRADE -> {
            Field(R.string.profile_path, draft.wsPath.orEmpty()) { value -> vm.edit { it.copy(wsPath = value) } }
            Field(R.string.profile_transport_host, draft.wsHost.orEmpty()) { value -> vm.edit { it.copy(wsHost = value) } }
        }
        VlessTransport.HTTP -> {
            Field(R.string.profile_path, draft.wsPath.orEmpty()) { value -> vm.edit { it.copy(wsPath = value) } }
            Field(R.string.profile_transport_host, draft.transportExtras.httpHosts.joinToString(",")) { value ->
                vm.edit {
                    it.copy(transportExtras = it.transportExtras.copy(httpHosts = value.split(',').map { host -> host.trim() }.filter { host -> host.isNotEmpty() }))
                }
            }
        }
        VlessTransport.GRPC -> Field(R.string.profile_service, draft.grpcServiceName.orEmpty()) { value ->
            vm.edit { it.copy(grpcServiceName = value) }
        }
        VlessTransport.XHTTP -> {
            Chips(
                R.string.profile_mode,
                XhttpMode.entries,
                draft.xhttpMode,
                { wire },
                enabled = !locked,
                error = fieldError(ProfileCheck.XhttpMode),
                reveal = ProfileCheck.XhttpMode,
            ) {
                val mode = this
                vm.edit { current ->
                    val switched = current.copy(xhttpMode = mode)
                    if (mode != XhttpMode.STREAM_ONE) {
                        switched
                    } else {
                        switched.copy(
                            xhttpExtra = switched.xhttpExtra?.copy(
                                download = switched.xhttpExtra?.download?.takeIf { it.hasContent() },
                            ),
                        )
                    }
                }
            }
            Field(R.string.profile_path, draft.xhttpPath.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.XhttpPath), reveal = ProfileCheck.XhttpPath) { value ->
                vm.edit { it.copy(xhttpPath = value) }
            }
            Field(R.string.profile_transport_host, draft.xhttpHost.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.XhttpHost), reveal = ProfileCheck.XhttpHost) { value ->
                vm.edit { it.copy(xhttpHost = value) }
            }
            Field(R.string.profile_padding, draft.xhttpExtra?.xPaddingBytes.orEmpty(), R.string.profile_padding_hint, !locked, fieldError(ProfileCheck.XhttpPadding), reveal = ProfileCheck.XhttpPadding) { value ->
                vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xPaddingBytes = value.ifBlank { null })) }
            }
            Text(stringResource(R.string.profile_xmux_hint), style = MaterialTheme.typography.bodySmall)
            val xmux = draft.xhttpExtra?.xmux
            Toggle(R.string.profile_xmux_enable, xmux != null, enabled = !locked) { enabled ->
                if (locked) return@Toggle
                vm.edit {
                    val next = if (enabled) xmux ?: XhttpXmux.coreDefaults() else null
                    it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = next))
                }
            }
            if (xmux != null) {
                if (xmux.requestsUnlimited()) {
                    Text(stringResource(R.string.profile_xmux_requests_warn), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                XmuxField(R.string.profile_xmux_concurrency, xmux.maxConcurrency, !locked, fieldError(ProfileCheck.XmuxConcurrency), ProfileCheck.XmuxConcurrency) { value ->
                    vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = xmux.copy(maxConcurrency = value))) }
                }
                XmuxField(R.string.profile_xmux_connections, xmux.maxConnections, !locked, fieldError(ProfileCheck.XmuxConnections), ProfileCheck.XmuxConnections) { value ->
                    vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = xmux.copy(maxConnections = value))) }
                }
                XmuxField(R.string.profile_xmux_reuse, xmux.cMaxReuseTimes, !locked, fieldError(ProfileCheck.XmuxReuse), ProfileCheck.XmuxReuse) { value ->
                    vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = xmux.copy(cMaxReuseTimes = value))) }
                }
                XmuxField(R.string.profile_xmux_requests, xmux.hMaxRequestTimes, !locked, fieldError(ProfileCheck.XmuxRequests), ProfileCheck.XmuxRequests) { value ->
                    vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = xmux.copy(hMaxRequestTimes = value))) }
                }
                XmuxField(R.string.profile_xmux_reusable, xmux.hMaxReusableSecs, !locked, fieldError(ProfileCheck.XmuxReusable), ProfileCheck.XmuxReusable) { value ->
                    vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = xmux.copy(hMaxReusableSecs = value))) }
                }
                Field(R.string.profile_xmux_keepalive, keepAliveText, enabled = !locked, error = fieldError(ProfileCheck.XmuxKeepAlive), reveal = ProfileCheck.XmuxKeepAlive) { value ->
                    onKeepAlive(value)
                    val period = optionalCounter(value)
                    if (value.isBlank() || period != null) {
                        vm.edit {
                            it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(xmux = xmux.copy(hKeepAlivePeriod = period)))
                        }
                    }
                }
            }
            DownloadFields(draft, locked, vm, fieldError, downloadPortText, onDownloadPort)
        }
        VlessTransport.KCP -> {
            Field(R.string.profile_kcp_mtu, kcpMtuText, error = fieldError(ProfileCheck.KcpMtu), reveal = ProfileCheck.KcpMtu) { value ->
                onKcpMtu(value)
                val mtu = optionalCounter(value)
                if (value.isBlank() || mtu != null) {
                    vm.edit { it.copy(transportExtras = it.transportExtras.copy(kcpMtu = mtu)) }
                }
            }
            Field(R.string.profile_kcp_tti, kcpTtiText, error = fieldError(ProfileCheck.KcpTti), reveal = ProfileCheck.KcpTti) { value ->
                onKcpTti(value)
                val tti = optionalCounter(value)
                if (value.isBlank() || tti != null) {
                    vm.edit { it.copy(transportExtras = it.transportExtras.copy(kcpTti = tti)) }
                }
            }
            Choice(R.string.profile_kcp_header, ProfilePolicy.kcpHeaders.toList(), draft.transportExtras.kcpHeader.orEmpty(), fieldError(ProfileCheck.KcpHeader), reveal = ProfileCheck.KcpHeader) { value ->
                vm.edit { it.copy(transportExtras = it.transportExtras.copy(kcpHeader = value.ifBlank { null })) }
            }
            Field(R.string.profile_kcp_seed, draft.transportExtras.kcpSeed.orEmpty()) { value ->
                vm.edit { it.copy(transportExtras = it.transportExtras.copy(kcpSeed = value.ifBlank { null })) }
            }
        }
        VlessTransport.TCP, VlessTransport.QUIC -> Unit
    }
}

@Composable
private fun TlsFields(draft: VlessProfile, vm: ProfileEditViewModel, realityError: String?, fingerprintError: String?) {
    Field(R.string.profile_sni, draft.sni.orEmpty(), R.string.profile_sni_hint) { value -> vm.edit { it.copy(sni = value.ifBlank { null }) } }
    Field(R.string.profile_alpn, draft.alpn.joinToString(",")) { value ->
        vm.edit { it.copy(alpn = value.split(',', ';').map { item -> item.trim() }.filter { item -> item.isNotEmpty() }) }
    }
    Choice(
        R.string.profile_fingerprint,
        listOf("") + ProfilePolicy.fingerprints.toList(),
        draft.fingerprint.orEmpty(),
        error = fingerprintError,
        reveal = ProfileCheck.Fingerprint,
    ) { value -> vm.edit { it.copy(fingerprint = value.ifBlank { null }) } }
    Toggle(R.string.profile_insecure, draft.tlsExtras.insecure) { value ->
        vm.edit { it.copy(tlsExtras = it.tlsExtras.copy(insecure = value)) }
    }
    Toggle(R.string.profile_fragment, draft.tlsExtras.fragment) { value ->
        vm.edit { it.copy(tlsExtras = it.tlsExtras.copy(fragment = value)) }
    }
    Toggle(R.string.profile_record_fragment, draft.tlsExtras.recordFragment) { value ->
        vm.edit { it.copy(tlsExtras = it.tlsExtras.copy(recordFragment = value)) }
    }
    if (draft.security == VlessSecurity.REALITY) {
        Field(R.string.profile_reality_key, draft.realityPublicKey.orEmpty(), error = realityError, reveal = ProfileCheck.RealityKey) { value ->
            vm.edit { it.copy(realityPublicKey = value) }
        }
        Field(R.string.profile_reality_sid, draft.realityShortId.orEmpty(), R.string.profile_reality_sid_hint) { value ->
            vm.edit { it.copy(realityShortId = value) }
        }
        Toggle(R.string.profile_reality_mlkem, draft.tlsExtras.realityMlkem) { value ->
            vm.edit { it.copy(tlsExtras = it.tlsExtras.copy(realityMlkem = value)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MissingProfile(onBack: () -> Unit) {
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.profile_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Text(
            UserErrorText.from(context, VpnError.ProfileNotFound),
            modifier = Modifier.padding(padding).padding(16.dp),
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun SectionTitle(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Section(title: Int, expanded: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            color = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun Field(
    label: Int,
    value: String,
    hint: Int? = null,
    enabled: Boolean = true,
    error: String? = null,
    reveal: ProfileCheck? = null,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        isError = error != null,
        label = { Text(stringResource(label)) },
        supportingText = when {
            error != null -> { { Text(error) } }
            hint != null -> { { Text(stringResource(hint)) } }
            else -> null
        },
        modifier = modifier.then(revealOf(reveal)).fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
private fun Choice(
    label: Int,
    options: List<String>,
    selected: String,
    error: String? = null,
    enabled: Boolean = true,
    reveal: ProfileCheck? = null,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(
            value = selected.ifEmpty { stringResource(R.string.profile_choice_empty) },
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            isError = error != null,
            label = { Text(stringResource(label)) },
            supportingText = error?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).then(revealOf(reveal)).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.ifEmpty { stringResource(R.string.profile_choice_empty) }) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun XmuxField(
    label: Int,
    value: String?,
    enabled: Boolean,
    error: String? = null,
    reveal: ProfileCheck? = null,
    onChange: (String?) -> Unit,
) {
    Field(label, value.orEmpty(), enabled = enabled, error = error, reveal = reveal) { text -> onChange(text.ifBlank { null }) }
}

@Composable
private fun DownloadFields(
    draft: VlessProfile,
    locked: Boolean,
    vm: ProfileEditViewModel,
    fieldError: (ProfileCheck) -> String?,
    portText: String,
    onPortText: (String) -> Unit,
) {
    val download = draft.xhttpExtra?.download
    if (download == null) {
        if (draft.xhttpMode == XhttpMode.STREAM_ONE) {
            Text(
                stringResource(R.string.profile_download_stream_one),
                modifier = revealOf(ProfileCheck.DownloadBlocked),
                style = MaterialTheme.typography.bodySmall,
            )
        } else if (!locked) {
            TextButton(onClick = {
                vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(download = XhttpDownload())) }
            }) { Text(stringResource(R.string.profile_download)) }
        }
        return
    }
    var confirmDelete by remember { mutableStateOf(false) }
    fun update(next: XhttpDownload) {
        val cleared = ProfileEditDecisions.clearedDownload(next)
        if (cleared == null) onPortText("")
        vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(download = cleared)) }
    }
    fieldError(ProfileCheck.DownloadBlocked)?.let { message ->
        Text(
            message,
            modifier = revealOf(ProfileCheck.DownloadBlocked),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Field(R.string.profile_download, download.server.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.DownloadServer), reveal = ProfileCheck.DownloadServer) { value ->
        update(download.copy(server = value.ifBlank { null }))
    }
    Field(R.string.profile_download_port, portText, enabled = !locked, error = fieldError(ProfileCheck.DownloadPort), reveal = ProfileCheck.DownloadPort) { value ->
        onPortText(value)
        val port = if (value.isBlank()) null else value.trim().toIntOrNull()?.takeIf { it in 1..65535 }
        if (value.isBlank() || port != null) update(download.copy(serverPort = port))
    }
    Field(R.string.profile_sni, download.sni.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.DownloadSni), reveal = ProfileCheck.DownloadSni) { value ->
        update(download.copy(sni = value.ifBlank { null }))
    }
    Chips(R.string.profile_security, VlessSecurity.entries, download.security, { wire }, enabled = !locked) {
        update(download.copy(security = this))
    }
    Field(R.string.profile_alpn, download.alpn.joinToString(","), enabled = !locked) { value ->
        update(download.copy(alpn = value.split(',', ';').map { item -> item.trim() }.filter { item -> item.isNotEmpty() }))
    }
    Choice(
        R.string.profile_fingerprint,
        listOf("") + ProfilePolicy.fingerprints.toList(),
        download.fingerprint.orEmpty(),
        error = fieldError(ProfileCheck.DownloadFingerprint),
        enabled = !locked,
        reveal = ProfileCheck.DownloadFingerprint,
    ) { value -> update(download.copy(fingerprint = value.ifBlank { null })) }
    Toggle(R.string.profile_insecure, download.insecure, enabled = !locked) { value ->
        update(download.copy(insecure = value))
    }
    if (download.security == VlessSecurity.REALITY) {
        Field(R.string.profile_reality_key, download.realityPublicKey.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.DownloadKey), reveal = ProfileCheck.DownloadKey) { value ->
            update(download.copy(realityPublicKey = value.ifBlank { null }))
        }
        Field(R.string.profile_reality_sid, download.realityShortId.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.DownloadShortId), reveal = ProfileCheck.DownloadShortId) { value ->
            update(download.copy(realityShortId = value.ifBlank { null }))
        }
        Toggle(R.string.profile_reality_mlkem, download.realityMlkem, enabled = !locked) { value ->
            update(download.copy(realityMlkem = value))
        }
    }
    Field(R.string.profile_download_detour, download.detour.orEmpty(), enabled = !locked, error = fieldError(ProfileCheck.DownloadDetour), reveal = ProfileCheck.DownloadDetour) { value ->
        update(download.copy(detour = value.ifBlank { null }))
    }
    if (download.stream != null) {
        Text(stringResource(R.string.profile_download_stream), style = MaterialTheme.typography.bodySmall)
    }
    if (!locked) {
        TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.profile_download_delete)) }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.profile_download_delete_title)) },
            text = { Text(stringResource(R.string.profile_download_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.edit { it.copy(xhttpExtra = (it.xhttpExtra ?: XhttpExtra()).copy(download = null)) }
                    onPortText("")
                    confirmDelete = false
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun <T> Chips(
    label: Int,
    options: List<T>,
    selected: T,
    labelOf: T.() -> String = { toString() },
    enabled: Boolean = true,
    error: String? = null,
    reveal: ProfileCheck? = null,
    onSelect: T.() -> Unit,
) {
    Text(
        stringResource(label),
        modifier = if (error == null) revealOf(reveal) else Modifier,
        style = MaterialTheme.typography.labelLarge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                enabled = enabled,
                onClick = { if (enabled) option.onSelect() },
                label = { Text(option.labelOf()) },
            )
        }
    }
    if (error != null) {
        Text(
            error,
            modifier = revealOf(reveal),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Toggle(label: Int, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label))
        Switch(checked = checked, onCheckedChange = { if (enabled) onChange(it) }, enabled = enabled)
    }
}

private val LocalFieldReveal = staticCompositionLocalOf<Map<ProfileCheck, BringIntoViewRequester>> { emptyMap() }

private enum class EditorSection { Transport, Tls, Mux, Advanced }

@Composable
private fun revealOf(check: ProfileCheck?): Modifier {
    val requester = check?.let { LocalFieldReveal.current[it] } ?: return Modifier
    return Modifier.bringIntoViewRequester(requester)
}

private fun ProfileCheck?.editorSection(): EditorSection? = when (this) {
    ProfileCheck.ConnectTimeout -> EditorSection.Advanced
    ProfileCheck.Fingerprint, ProfileCheck.RealityKey -> EditorSection.Tls
    ProfileCheck.Mux -> EditorSection.Mux
    ProfileCheck.KcpHeader, ProfileCheck.KcpMtu, ProfileCheck.KcpTti,
    ProfileCheck.XhttpMode, ProfileCheck.XhttpPath, ProfileCheck.XhttpHost, ProfileCheck.XhttpPadding,
    ProfileCheck.XmuxConcurrency, ProfileCheck.XmuxConnections, ProfileCheck.XmuxReuse,
    ProfileCheck.XmuxRequests, ProfileCheck.XmuxReusable, ProfileCheck.XmuxKeepAlive,
    ProfileCheck.DownloadServer, ProfileCheck.DownloadPort, ProfileCheck.DownloadSni,
    ProfileCheck.DownloadDetour, ProfileCheck.DownloadFingerprint, ProfileCheck.DownloadKey,
    ProfileCheck.DownloadShortId, ProfileCheck.DownloadBlocked,
    -> EditorSection.Transport
    else -> null
}

private fun copy(context: android.content.Context, text: String): Boolean {
    if (text.isBlank()) return false
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    return runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("link", text)) }.isSuccess
}

private fun ProfileIssue.editField(): ProfileCheck? = field ?: error.impliedCheck()

private fun VpnError.impliedCheck(): ProfileCheck? = when (this) {
    VpnError.ProfileNameRequired -> ProfileCheck.Name
    VpnError.ProfileHostRequired -> ProfileCheck.Host
    VpnError.ProfilePortInvalid -> ProfileCheck.Port
    VpnError.ProfileUuidInvalid -> ProfileCheck.Uuid
    VpnError.ProfileSecretUnavailable -> ProfileCheck.Password
    VpnError.ProfileEncryptionInvalid -> ProfileCheck.Encryption
    VpnError.ProfileRealityIncomplete -> ProfileCheck.RealityKey
    else -> null
}

private fun optionalCounter(text: String): Long? = text.trim().toLongOrNull()?.takeIf { it >= 0 }

private fun counterTextInvalid(text: String): Boolean = text.isNotBlank() && optionalCounter(text) == null

private fun optionalPortInvalid(text: String): Boolean {
    if (text.isBlank()) return false
    val port = text.trim().toIntOrNull()
    return port == null || port !in 1..65535
}
