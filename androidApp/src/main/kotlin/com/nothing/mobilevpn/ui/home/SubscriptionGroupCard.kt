package com.nothing.mobilecore.ui.home

import android.content.res.Configuration
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.nothing.mobilecore.R
import com.nothing.mobilecore.platform.subscriptions.SubscriptionGroup
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.ui.NothingVpnTheme
import com.nothing.mobilecore.ui.UserErrorText
import java.text.DateFormat
import java.util.Date

private val groupTop = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
private val groupBottom = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
private val groupClosed = RoundedCornerShape(16.dp)

@Composable
internal fun SubscriptionGroupHeader(
    group: SubscriptionGroup,
    expanded: Boolean,
    containsActive: Boolean,
    hasRows: Boolean,
    onToggle: () -> Unit,
    onRefresh: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val expandAction = stringResource(if (expanded) R.string.subscription_hide else R.string.subscription_show)
    val expandedState = stringResource(if (expanded) R.string.subscription_expanded else R.string.subscription_collapsed)
    val refreshLabel = stringResource(R.string.subscription_refresh)
    val updatingLabel = stringResource(R.string.subscription_updating)
    val count = pluralStringResource(R.plurals.subscription_server_count, group.accepted, group.accepted)
    val summary = subscriptionSummaryVariants(group.metadata)

    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(if (expanded && hasRows) groupTop else groupClosed)
            .background(colors.surfaceContainerHigh)
            .clickable(onClickLabel = expandAction, role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = expandedState }
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            modifier = Modifier.padding(start = 10.dp, end = 6.dp).size(20.dp),
        )
        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    group.metadata.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.subscription_count_compact, group.accepted),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSecondaryContainer,
                    maxLines = 1,
                    modifier = Modifier
                        .background(colors.secondaryContainer, RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                        .clearAndSetSemantics { contentDescription = count },
                )
                if (!expanded && containsActive) {
                    Icon(
                        Icons.Filled.Check, stringResource(R.string.home_profile_active),
                        Modifier.size(16.dp), tint = colors.primary,
                    )
                }
                if (group.error != null) {
                    Icon(
                        Icons.Filled.Warning, stringResource(R.string.subscription_refresh_failed),
                        Modifier.size(16.dp), tint = colors.error,
                    )
                }
            }
            if (summary.isNotEmpty()) SubscriptionSummary(summary)
        }
        IconButton(onClick = onRefresh, enabled = !group.updating, modifier = Modifier.size(48.dp)) {
            if (group.updating) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp).semantics { contentDescription = updatingLabel },
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(Icons.Filled.Refresh, contentDescription = refreshLabel)
            }
        }
        Box {
            IconButton(onClick = { showMenu = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.subscription_actions))
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.subscription_details)) }, onClick = {
                    showMenu = false
                    onDetails()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.subscription_delete)) }, onClick = {
                    showMenu = false
                    onDelete()
                })
            }
        }
    }
}

@Composable
internal fun SubscriptionProfileRow(
    profile: VlessProfile,
    isActive: Boolean,
    isLast: Boolean,
    latency: String?,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLatency: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = if (isLast) Modifier.clip(groupBottom) else Modifier
    Column(
        Modifier.fillMaxWidth().then(shape)
            .background(if (isActive) colors.secondaryContainer else colors.surfaceContainerLow),
    ) {
        Row(
            Modifier.fillMaxWidth().selectable(selected = isActive, onClick = onSelect)
                .heightIn(min = 56.dp).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        profile.name, modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (isActive) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = colors.primary)
                }
                val secondary = if (isActive) colors.onSecondaryContainer else colors.onSurfaceVariant
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${profile.host}:${profile.port}", modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodySmall, color = secondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    latency?.let {
                        Text(
                            "· $it", style = MaterialTheme.typography.bodySmall, color = secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val favoriteLabel = stringResource(if (profile.favorite) R.string.home_unfavorite else R.string.home_favorite)
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(48.dp).semantics {
                contentDescription = favoriteLabel
            }) {
                if (profile.favorite) {
                    Icon(Icons.Filled.Star, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
                } else {
                    Text("☆", style = MaterialTheme.typography.titleLarge, color = colors.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics { })
                }
            }
            ProfileActionsMenu(onEdit = null, onLatency = onLatency, onDuplicate = onDuplicate, onShare = onShare)
        }
        if (!isLast) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
    }
}

@Composable
internal fun SubscriptionDetailsDialog(group: SubscriptionGroup, onClose: () -> Unit) {
    val context = LocalContext.current
    val metadata = group.metadata
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.subscription_details)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(metadata.title, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.subscription_imported, group.accepted, group.skipped))
                Text(stringResource(R.string.subscription_last_success, date.format(Date(group.lastSuccessAt))))
                Text(stringResource(R.string.subscription_interval, metadata.intervalHours))
                metadata.usedBytes()?.let {
                    Text(stringResource(R.string.subscription_used, Formatter.formatFileSize(context, it)))
                }
                metadata.uploadBytes?.let {
                    Text(stringResource(R.string.subscription_uploaded, Formatter.formatFileSize(context, it)))
                }
                metadata.downloadBytes?.let {
                    Text(stringResource(R.string.subscription_downloaded, Formatter.formatFileSize(context, it)))
                }
                metadata.totalBytes?.let {
                    Text(if (it == 0L) stringResource(R.string.subscription_unlimited)
                    else stringResource(R.string.subscription_total, Formatter.formatFileSize(context, it)))
                }
                metadata.expiresAtSeconds?.let {
                    Text(if (it == 0L) stringResource(R.string.subscription_no_expiry)
                    else stringResource(R.string.subscription_expiry, date.format(Date(it * 1_000))))
                }
                group.error?.let { Text(UserErrorText.from(context, it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.subscription_close_details)) } },
    )
}

@Composable
private fun subscriptionSummaryVariants(metadata: SubscriptionMetadata): List<String> {
    val context = LocalContext.current
    val used = (metadata.usedBytes() ?: metadata.uploadBytes ?: metadata.downloadBytes)
        ?.let { Formatter.formatShortFileSize(context, it) }
    val total = metadata.totalBytes
    val traffic = when {
        total == null -> used
        total == 0L -> used?.let { stringResource(R.string.subscription_usage_ratio, it, "∞") }
            ?: stringResource(R.string.subscription_unlimited_short)
        used != null -> stringResource(R.string.subscription_usage_ratio, used, Formatter.formatShortFileSize(context, total))
        else -> stringResource(R.string.subscription_total, Formatter.formatShortFileSize(context, total))
    }
    val locale = LocalConfiguration.current.locales[0]
    val shortDate = remember(locale) { DateFormat.getDateInstance(DateFormat.SHORT, locale) }
    val expiry = metadata.expiresAtSeconds?.takeIf { it > 0 }?.let {
        stringResource(R.string.subscription_expiry_short, shortDate.format(Date(it * 1_000)))
    }
    return listOfNotNull(
        if (traffic != null && expiry != null) "$traffic · $expiry" else null,
        traffic,
        expiry,
        used,
    ).distinct()
}

/** Оставляем только те сведения, которые помещаются целиком. */
@Composable
private fun SubscriptionSummary(variants: List<String>) {
    val style = MaterialTheme.typography.bodySmall
    val textMeasurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val fitting = remember(width, variants, style, textMeasurer) {
            variants.firstOrNull {
                textMeasurer.measure(AnnotatedString(it), style = style, softWrap = false, maxLines = 1).size.width <= width
            }
        }
        fitting?.let {
            Text(it, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

private fun SubscriptionMetadata.usedBytes(): Long? {
    val uploaded = uploadBytes ?: return null
    val downloaded = downloadBytes ?: return null
    return uploaded.coerceAtMost(Long.MAX_VALUE - downloaded) + downloaded
}

@Preview(name = "Subscription • light", widthDp = 320, locale = "ru", showBackground = true)
@Preview(name = "Subscription • dark", widthDp = 320, locale = "en", showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SubscriptionGroupPreview() {
    val group = SubscriptionGroup(
        id = "preview", metadata = SubscriptionMetadata(
            title = "Northern routes", uploadBytes = 200_000_000, downloadBytes = 1_000_000_000,
            totalBytes = 20_000_000_000, expiresAtSeconds = 1_802_404_800,
        ),
        lastSuccessAt = 1_798_761_600_000, error = null, accepted = 2, skipped = 0, updating = false,
    )
    NothingVpnTheme {
        Column(Modifier.padding(16.dp)) {
            SubscriptionGroupHeader(group, true, true, true, {}, {}, {}, {})
            SubscriptionProfileRow(
                VlessProfile(id = "one", name = "Helsinki", uuid = "", host = "one.example.test", port = 443, favorite = true),
                true, false, "28 ms", {}, {}, {}, {}, {},
            )
            SubscriptionProfileRow(
                VlessProfile(id = "two", name = "Stockholm", uuid = "", host = "two.example.test", port = 443),
                false, true, null, {}, {}, {}, {}, {},
            )
        }
    }
}
