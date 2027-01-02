package com.opus.airvia

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The Settings tab, laid out as Material 3 settings lists: a small section
 * label above a card of [ListItem] rows. Order: permissions, capture picker, appearance,
 * playback, updates, and Developer mode last (it also unlocks the Logs page and the developer-only settings).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    devMode: Boolean,
    onDevMode: (Boolean) -> Unit,
    onOpenLogs: () -> Unit,
    metaAccessGranted: Boolean,
    onGrantMetaAccess: () -> Unit,
    notificationsEnabled: Boolean = true,
    onManageNotifications: () -> Unit = {},
    keyServiceEnabled: Boolean = false,
    keyServiceStuck: Boolean = false,
    batteryExempt: Boolean = true,
    onBatteryExempt: () -> Unit = {},
    onBatteryRevoke: () -> Unit = {},
    keyLeakAt: Long = 0L,
    keyRoutedAt: Long = 0L,
    onOpenKeyService: () -> Unit = {},
    onResetKeyCheck: () -> Unit = {},
    placeholderEnabled: Boolean,
    onTogglePlaceholder: (Boolean) -> Unit,
    selectedApps: Set<String>,
    onOpenApps: () -> Unit,
    onCaptureAllApps: () -> Unit,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeMode: (ThemeMode) -> Unit = {},
    hiRes: Boolean = false,
    onHiRes: (Boolean) -> Unit = {},
    autoReconnect: Boolean = true,
    onAutoReconnect: (Boolean) -> Unit = {},
    updateStatus: String = "",
    onCheckUpdates: () -> Unit = {},
    // Developer-only fix kill switches (Chromecast 1.3.9, PTP 1.3.13,
    // volume re-rank 1.3.15, address follow 1.3.18); all ON by default.
    castFixEndZombie: Boolean = true,
    onCastFixEndZombie: (Boolean) -> Unit = {},
    castFixWaitForClient: Boolean = true,
    onCastFixWaitForClient: (Boolean) -> Unit = {},
    castFixAsyncInit: Boolean = true,
    onCastFixAsyncInit: (Boolean) -> Unit = {},
    castFixDedupeByDeviceId: Boolean = true,
    onCastFixDedupeByDeviceId: (Boolean) -> Unit = {},
    castFixStandingDiscovery: Boolean = true,
    onCastFixStandingDiscovery: (Boolean) -> Unit = {},
    castFixMainHopTimeout: Boolean = true,
    onCastFixMainHopTimeout: (Boolean) -> Unit = {},
    ptpWatchdog: Boolean = true,
    onPtpWatchdog: (Boolean) -> Unit = {},
    volumeReRank: Boolean = true,
    onVolumeReRank: (Boolean) -> Unit = {},
    legacyAvrV2: Boolean = true,
    onLegacyAvrV2: (Boolean) -> Unit = {},
    followAddressChanges: Boolean = true,
    onFollowAddressChanges: (Boolean) -> Unit = {},
) {
    // Centre and cap the width so tablets / foldables don't stretch rows.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
        ) {
            // --- Permissions ------------------------------------------
            item { SettingsSectionLabel(SettingsText.settings_section_permissions) }
            item {
                val notifications = if (metaAccessGranted) PermissionState.ON else PermissionState.OFF
                val volume = volumeState(keyServiceEnabled, keyServiceStuck)
                SettingsCard {
                    PermissionRow(
                        state = volume,
                        title = SettingsText.settings_keys_title,
                        reason = SettingsText.settings_keys_reason,
                        howTo = if (volume == PermissionState.STOPPED) {
                            SettingsText.settings_keys_how_stopped
                        } else {
                            SettingsText.settings_keys_how
                        },
                        onAllow = onOpenKeyService,
                        onManage = onOpenKeyService,
                    )
                    // Hidden for now: forgets what Airvia detected about
                    // this phone (keyLeakAt / keyRoutedAt).
                    if (SHOW_KEY_RESET && (keyLeakAt > 0L || keyRoutedAt > 0L)) {
                        TextButton(
                            onClick = onResetKeyCheck,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(end = 8.dp),
                        ) { Text(SettingsText.settings_keys_reset) }
                    }
                    PermissionRow(
                        state = if (batteryExempt) PermissionState.ON else PermissionState.OFF,
                        title = SettingsText.settings_background_title,
                        reason = SettingsText.settings_background_reason,
                        howTo = SettingsText.settings_background_how,
                        onAllow = onBatteryExempt,
                        onManage = onBatteryRevoke,
                    )
                    // Android asks for this one itself, so the row only
                    // shows while it is missing.
                    if (!notificationsEnabled) {
                        PermissionRow(
                            state = PermissionState.OFF,
                            title = SettingsText.settings_post_title,
                            reason = SettingsText.settings_post_reason,
                            howTo = SettingsText.settings_post_how,
                            onAllow = onManageNotifications,
                            onManage = onManageNotifications,
                        )
                    }
                    PermissionRow(
                        state = notifications,
                        title = SettingsText.settings_notif_title,
                        reason = SettingsText.settings_notif_reason,
                        howTo = SettingsText.settings_notif_how,
                        onAllow = onGrantMetaAccess,
                        onManage = onGrantMetaAccess,
                    )
                }
            }

            // --- Per-app capture --------------------------------------
            item { SettingsSectionLabel(SettingsText.settings_section_capture) }
            item {
                SettingsCard {
                    ListItem(
                        modifier = Modifier.clickable(onClick = onOpenApps),
                        colors = rowColors(),
                        headlineContent = { Text(selectedAppsLabel(selectedApps.size)) },
                        supportingContent = {
                            Text(
                                if (selectedApps.isEmpty()) SettingsText.settings_capture_summary_all else SettingsText.settings_capture_summary_some,
                            )
                        },
                        trailingContent = {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                        },
                    )
                    if (selectedApps.isNotEmpty()) {
                        TextButton(
                            onClick = onCaptureAllApps,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(end = 8.dp),
                        ) { Text(SettingsText.settings_capture_clear) }
                    }
                }
            }

            // --- Appearance -------------------------------------------
            item { SettingsSectionLabel(SettingsText.settings_section_appearance) }
            item {
                SettingsCard {
                    ListItem(
                        colors = rowColors(),
                        headlineContent = { Text(SettingsText.settings_theme_title) },
                        supportingContent = { Text(SettingsText.settings_theme_summary) },
                    )
                    val modes = ThemeMode.values()
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        modes.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = themeMode == mode,
                                onClick = { onThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                            ) {
                                Text(
                                    when (mode) {
                                            ThemeMode.SYSTEM -> SettingsText.settings_theme_system
                                            ThemeMode.LIGHT -> SettingsText.settings_theme_light
                                            ThemeMode.DARK -> SettingsText.settings_theme_dark
                                            ThemeMode.GLASS -> SettingsText.settings_theme_glass
                                        },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // --- Updates ----------------------------------------------
            item { SettingsSectionLabel(SettingsText.settings_section_updates) }
            item {
                val context = LocalContext.current
                val versionName = remember {
                    try {
                        context.packageManager
                            .getPackageInfo(context.packageName, 0).versionName
                    } catch (_: Exception) {
                        null
                    }
                }
                SettingsCard {
                    ListItem(
                        colors = rowColors(),
                        headlineContent = {
                            Text(
                                SettingsText.settings_version(versionName ?: SettingsText.settings_version_unknown),
                            )
                        },
                        supportingContent = {
                            Text(updateStatus.ifEmpty { SettingsText.settings_updates_default })
                        },
                        trailingContent = {
                            TextButton(onClick = onCheckUpdates) {
                                Text(SettingsText.settings_updates_check)
                            }
                        },
                    )
                }
            }

            // --- Developer (last, as in Android's own Settings) -------
            item { SettingsSectionLabel(SettingsText.settings_section_developer) }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = devMode,
                        onCheckedChange = onDevMode,
                        title = SettingsText.settings_dev_title,
                        description = SettingsText.settings_dev_summary,
                    )
                    if (devMode) {
                        ListItem(
                            modifier = Modifier.clickable(onClick = onOpenLogs),
                            colors = rowColors(),
                            headlineContent = {
                                Text(SettingsText.settings_dev_open_log)
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                        )
                    }
                }
            }

            // --- Playback (developer mode only) -----------------------
            if (devMode) {
                item { SettingsSectionLabel(SettingsText.settings_section_playback) }
                item {
                    SettingsCard {
                        SwitchRow(
                            checked = hiRes,
                            onCheckedChange = onHiRes,
                            title = SettingsText.settings_hires_title,
                            description = SettingsText.settings_hires_summary,
                        )
                        SwitchRow(
                            checked = autoReconnect,
                            onCheckedChange = onAutoReconnect,
                            title = SettingsText.settings_reconnect_title,
                            description = SettingsText.settings_reconnect_summary,
                        )
                        SwitchRow(
                            checked = placeholderEnabled,
                            onCheckedChange = onTogglePlaceholder,
                            title = SettingsText.settings_dev_placeholder_title,
                            description = SettingsText.settings_dev_placeholder_summary,
                        )
                    }
                }
            }

            // --- Fix switches (developer mode only) -------------------
            if (devMode) {
                item { SettingsSectionLabel("Chromecast fixes") }
                item {
                    SettingsCard {
                        SwitchRow(
                            checked = castFixEndZombie,
                            onCheckedChange = onCastFixEndZombie,
                            title = "End stuck sessions",
                            description = "If a Chromecast connect hangs, end the half-started session so the next tap starts clean instead of failing instantly.",
                        )
                        SwitchRow(
                            checked = castFixWaitForClient,
                            onCheckedChange = onCastFixWaitForClient,
                            title = "Wait for the media client",
                            description = "After a session starts, wait up to 5 s for its media client before giving up.",
                        )
                        SwitchRow(
                            checked = castFixAsyncInit,
                            onCheckedChange = onCastFixAsyncInit,
                            title = "Async Cast setup",
                            description = "Initialise the Cast framework the way Google documents it, once at startup, instead of lazily on first tap.",
                        )
                        SwitchRow(
                            checked = castFixDedupeByDeviceId,
                            onCheckedChange = onCastFixDedupeByDeviceId,
                            title = "One entry per device",
                            description = "List each Chromecast once, keyed by its stable device id, instead of once per route.",
                        )
                        SwitchRow(
                            checked = castFixStandingDiscovery,
                            onCheckedChange = onCastFixStandingDiscovery,
                            title = "Keep discovering while casting",
                            description = "Keep Cast discovery running while the cast service lives, so routes don't vanish between taps.",
                        )
                        SwitchRow(
                            checked = castFixMainHopTimeout,
                            onCheckedChange = onCastFixMainHopTimeout,
                            title = "Strict main-thread hops",
                            description = "Fail a connect fast with the hop's name when the main thread doesn't answer in 10 s, instead of hanging 20 s.",
                        )
                    }
                }
                item { SectionFooter("If Chromecast doesn't connect, turn switches off one at a time and tap again after each.") }

                item { SettingsSectionLabel("Sonos PTP") }
                item {
                    SettingsCard {
                        SwitchRow(
                            checked = ptpWatchdog,
                            onCheckedChange = onPtpWatchdog,
                            title = "PTP watchdog fallback",
                            description = "If a Sonos stops answering PTP timing for 5 s, fall back to NTP, then AirPlay 1, instead of streaming silence.",
                        )
                    }
                }

                item { SettingsSectionLabel("Connection and volume") }
                item {
                    SettingsCard {
                        SwitchRow(
                            checked = volumeReRank,
                            onCheckedChange = onVolumeReRank,
                            title = "Volume re-rank",
                            description = "While another app is playing, briefly re-bump Airvia's volume session to the top every 20 s so the hardware volume keys keep reaching the speaker instead of the phone.",
                        )
                        SwitchRow(
                            checked = followAddressChanges,
                            onCheckedChange = onFollowAddressChanges,
                            title = "Follow speaker address changes",
                            description = "If a speaker's network address changes (router reassigns it), reconnect and the speaker list follow it to the new address instead of dialing the old one.",
                        )
                    }
                }

                item { SettingsSectionLabel("Old AirPlay receivers") }
                item {
                    SettingsCard {
                        SwitchRow(
                            checked = legacyAvrV2,
                            onCheckedChange = onLegacyAvrV2,
                            title = "Legacy AVR session v2",
                            description = "For old Denon/Pioneer-class AirPlay 1 receivers that never answer RECORD: try the legacy session without auth-setup first (audio starts even if RECORD stays silent), then with auth-setup, then encrypted. Only the exact old-receiver signature is affected. Off restores the previous session exactly.",
                        )
                    }
                }
            }
        }
    }
}

/** Shows the volume-control "Reset" button (detection reset). Hidden
 *  for now; the code path stays. */
private const val SHOW_KEY_RESET = false

/** "All apps" / "1 app selected" / "N apps selected". */
internal fun selectedAppsLabel(count: Int): String = when (count) {
    0 -> SettingsText.settings_capture_all_apps
    1 -> SettingsText.settings_capture_one_app
    else -> SettingsText.settings_capture_n_apps(count)
}

/** Section heading (small, primary-coloured); marked as a heading for screen readers. */
@Composable
internal fun SettingsSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, top = 8.dp)
            .semantics { heading() },
    )
}

/** Page-level heading used by sub-pages (e.g. the app picker). */
@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() },
    )
}

/** Small explanatory note under a section. */
@Composable
private fun SectionFooter(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** The rounded surface a group of settings rows sits on (theme shape + container role). */
@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        content = content,
    )
}

/** Rows are transparent so the card's container colour shows through. */
@Composable
private fun rowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

/**
 * One permission: status icon, name, why it is needed and a button that leads
 * to where Android lets the user change it. A button rather than a [Switch],
 * because Airvia cannot flip these itself.
 */
@Composable
private fun PermissionRow(
    state: PermissionState,
    title: String,
    reason: String,
    howTo: String,
    onAllow: () -> Unit,
    onManage: () -> Unit,
) {
    ListItem(
        colors = rowColors(),
        leadingContent = {
            Icon(
                if (state == PermissionState.ON) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = when (state) {
                    PermissionState.ON -> SettingsText.settings_permission_on
                    PermissionState.OFF -> SettingsText.settings_permission_off
                    PermissionState.STOPPED -> SettingsText.settings_permission_stopped
                },
            )
        },
        headlineContent = { Text(title) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(reason)
                if (state != PermissionState.ON) {
                    Text(howTo, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        trailingContent = {
            // A stopped service is already allowed; it needs managing.
            if (state == PermissionState.OFF) {
                FilledTonalButton(onClick = onAllow) {
                    Text(SettingsText.settings_permission_allow)
                }
            } else {
                TextButton(onClick = onManage) {
                    Text(SettingsText.settings_permission_manage)
                }
            }
        },
    )
}

/**
 * A labelled on/off setting: a [ListItem] with a trailing [Switch]. The whole
 * row toggles (not just the switch) and is announced as one switch.
 */
@Composable
internal fun SwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    description: String,
) {
    ListItem(
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        colors = rowColors(),
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

/**
 * Header for pages opened from Settings: a stock [TopAppBar] with a back arrow,
 * the page title plus optional subtitle, and optional trailing actions.
 * Transparent and inset-free: the page's own scaffold already pads for bars.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubPageHeader(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                SectionTitle(title)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Settings",
                    )
                }
            }
        },
        actions = actions,
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
    )
}
