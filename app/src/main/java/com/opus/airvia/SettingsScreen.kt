package com.opus.airvia

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The Settings tab: capture picker, now-playing access, appearance,
 * playback, updates, and the Developer mode switch (which also unlocks
 * the Logs page).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    devMode: Boolean,
    onDevMode: (Boolean) -> Unit,
    onOpenLogs: () -> Unit,
    sleepMinutes: Int,
    onSleepTimer: (Int) -> Unit,
    castActive: Boolean,
    nowPlaying: NowPlayingInfo?,
    metaAccessGranted: Boolean,
    onGrantMetaAccess: () -> Unit,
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
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // --- Now playing ----------------------------------------------
        item {
            Text(
                "Now playing",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "Allow notification access so Airvia can:\n" +
                            "• show the song title, artist and album art on " +
                            "your speakers\n" +
                            "• keep your volume buttons controlling the " +
                            "speakers when another app grabs them",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (metaAccessGranted) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Enabled",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            // Android only lets the user revoke this in system
                            // settings, so Reset opens that page.
                            TextButton(onClick = onGrantMetaAccess) { Text("Reset") }
                        }
                    } else {
                        Button(onClick = onGrantMetaAccess) {
                            Text("Allow notification access")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Without it, casting still works. Use " +
                            "\"Take volume control\" in the notification " +
                            "or speaker picker to get the volume buttons back.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (devMode) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = placeholderEnabled,
                                onCheckedChange = { checked -> onTogglePlaceholder(checked) },
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Show Airvia as track info when an app provides none",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    "The speaker shows the Airvia name and logo " +
                                        "instead of a blank player. Real track " +
                                        "info always replaces it.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // --- Per-app capture -------------------------------------------
        item {
            Text(
                "Capture from",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selectedApps.isEmpty()) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (selectedApps.isEmpty()) {
                                "All apps"
                            } else {
                                "${selectedApps.size} app(s) selected"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (selectedApps.isEmpty()) {
                                "Every app's audio is cast."
                            } else {
                                "Only the ticked apps are cast. Takes effect " +
                                    "on the next cast."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (selectedApps.isNotEmpty()) {
                        TextButton(onClick = onCaptureAllApps) { Text("Reset") }
                    }
                    TextButton(onClick = onOpenApps) { Text("Choose apps") }
                }
            }
        }
        // --- Appearance (1.3.0) -----------------------------------------
        item {
            Text(
                "Appearance",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (mode in ThemeMode.values()) {
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onThemeMode(mode) },
                                label = {
                                    Text(
                                        when (mode) {
                                            ThemeMode.SYSTEM -> "System"
                                            ThemeMode.LIGHT -> "Light"
                                            ThemeMode.DARK -> "Dark"
                                            ThemeMode.GLASS -> "Glass"
                                        },
                                    )
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Glass is a frosted deep-navy look with translucent " +
                            "panels. On Android 12+ the glow behind the panels " +
                            "is blurred; on older versions it shows as a soft " +
                            "gradient.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // --- Playback (1.3.0) --------------------------------------------
        item {
            Text(
                "Playback",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = hiRes,
                            onCheckedChange = { onHiRes(it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Hi-res 48 kHz mode",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "Keeps the phone's native 48 kHz audio instead " +
                                    "of converting to 44.1 kHz for AirPlay 2. " +
                                    "AirPlay 1 (RAOP) always stays 44.1 kHz. A " +
                                    "speaker that refuses 48 kHz is retried at " +
                                    "44.1 kHz automatically. Applies to the " +
                                    "next cast.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = autoReconnect,
                            onCheckedChange = { onAutoReconnect(it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Auto-reconnect dropped speakers",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "If a speaker drops mid-cast (Wi-Fi hiccup, " +
                                    "speaker restart), Airvia retries it a few " +
                                    "times while the cast is running. A manual " +
                                    "stop never reconnects.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // --- Updates + automation (1.3.0) ----------------------------------
        item {
            Text(
                "Updates & automation",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Check for updates",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                updateStatus.ifEmpty {
                                    "Stable releases from GitHub. Test builds " +
                                        "are never offered here."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onCheckUpdates) { Text("Check now") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Tasker / MacroDroid: send a broadcast to " +
                            "com.opus.airvia.action.CAST_SPEAKER (extra " +
                            "\"speaker\" = name or IP), STOP_CAST, SET_VOLUME " +
                            "(extra \"volume\" 0-100) or STEP_VOLUME (extra " +
                            "\"delta\"). Casting still shows Android's " +
                            "capture-consent prompt unless a cast is already " +
                            "running — that's a platform rule. Any app on this " +
                            "phone can send these broadcasts; they can only " +
                            "start/stop casts and change speaker volume.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }


        // --- Sleep timer (moved from the Cast tab) -----------------------
        item {
            Text(
                "Sleep timer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (m in listOf(0, 15, 30, 60)) {
                            androidx.compose.material3.FilterChip(
                                selected = sleepMinutes == m,
                                enabled = castActive,
                                onClick = { onSleepTimer(m) },
                                label = { Text(if (m == 0) "Off" else "$m min") },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        (if (castActive) {
                            "Stops casting after the chosen time. "
                        } else {
                            "Start casting to set a sleep timer. "
                        }) + "Casting also stops itself after 5 silent minutes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // --- Developer mode -------------------------------------------
        item {
            Text(
                "Developer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Developer mode",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "Show speaker addresses, connection details, " +
                                    "Connect by IP, Speaker Doctor and the log.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = devMode, onCheckedChange = onDevMode)
                    }
                    if (devMode) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onOpenLogs) { Text("Open connection log") }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}
