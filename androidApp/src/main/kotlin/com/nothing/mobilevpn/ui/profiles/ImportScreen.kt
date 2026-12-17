package com.nothing.mobilecore.ui.profiles

import android.widget.Toast
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import com.nothing.mobilecore.R
import com.nothing.mobilecore.shared.infrastructure.ShareLinkParser
import com.nothing.mobilecore.ui.UserErrorText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImportRoute(vm: ImportViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var link by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var msgIsError by remember { mutableStateOf(false) }
    val importInProgress by vm.importInProgress.collectAsState()
    val normalizedLink = link.trim()
    val isSubscription = vm.isSubscriptionInput(normalizedLink)
    val subscriptionHost = remember(normalizedLink) { vm.previewSubscriptionHost(normalizedLink) }
    val inputError = when {
        normalizedLink.isEmpty() -> resources.getString(R.string.import_hint_empty)
        isSubscription -> if (subscriptionHost == null) resources.getString(R.string.subscription_error_url) else null
        ShareLinkParser.isDeferred(normalizedLink) -> resources.getString(R.string.user_error_link_scheme_deferred)
        !ShareLinkParser.isSupported(normalizedLink) -> resources.getString(R.string.subscription_import_hint)
        else -> null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = link,
                onValueChange = {
                    link = it
                    msg = null
                },
                label = { Text(stringResource(R.string.import_hint_empty)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !importInProgress,
                isError = inputError != null && normalizedLink.isNotEmpty(),
            )
            if (inputError != null && normalizedLink.isNotEmpty()) {
                Text(inputError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            subscriptionHost?.let {
                Text(stringResource(R.string.subscription_confirm_host, it))
            }
            msg?.let {
                Text(
                    text = it,
                    color = if (msgIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (importInProgress) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Button(
                onClick = {
                    if (isSubscription) {
                        vm.addSubscription(normalizedLink) { result ->
                            msg = result.fold(
                                onSuccess = { resources.getString(R.string.subscription_imported, it.accepted, it.skipped) },
                                onFailure = { UserErrorText.from(context, it) },
                            )
                            msgIsError = result.isFailure
                            if (result.isSuccess) link = ""
                        }
                    } else {
                        vm.importLink(normalizedLink) { result ->
                            msg = result.fold(
                                onSuccess = { resources.getString(R.string.import_success_prefix, it.name) },
                                onFailure = { UserErrorText.from(context, it) },
                            )
                            msgIsError = result.isFailure
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !importInProgress && inputError == null,
            ) { Text(stringResource(if (isSubscription) R.string.subscription_add else R.string.import_action)) }
        }
    }
}

@Composable
internal fun QrSubscriptionConfirmation(vm: ImportViewModel) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val host = vm.qrHost.collectAsState().value ?: return
    val loading by vm.importInProgress.collectAsState()
    AlertDialog(
        onDismissRequest = vm::dismissQrSubscription,
        title = { Text(stringResource(R.string.subscription_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.subscription_confirm_host, host))
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                enabled = !loading,
                onClick = {
                    vm.confirmQrSubscription { result ->
                        val message = result.fold(
                            onSuccess = { resources.getString(R.string.subscription_imported, it.accepted, it.skipped) },
                            onFailure = { UserErrorText.from(context, it) },
                        )
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                },
            ) { Text(stringResource(R.string.subscription_add)) }
        },
        dismissButton = {
            TextButton(onClick = vm::dismissQrSubscription, enabled = !loading) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
