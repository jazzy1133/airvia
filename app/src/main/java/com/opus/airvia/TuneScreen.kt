package com.opus.airvia

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The Tune tab: 5-band EQ + preamp (applied live to the cast stream),
 * now-playing metadata access, and the per-app capture picker.
 * (AppEntry and the picker's search filter live in AppSearch.kt,
 * Android-free so the JVM suite can test them.)
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TuneScreen(
    eqGains: DoubleArray,
    eqPreamp: Double,
    onEqChange: (DoubleArray, Double) -> Unit,
    nowPlaying: NowPlayingInfo?,
    metaAccessGranted: Boolean,
    onGrantMetaAccess: () -> Unit,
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
    apps: List<AppEntry>,
    selectedApps: Set<String>,
    onToggleApp: (String, Boolean) -> Unit,
    onCaptureAllApps: () -> Unit,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeMode: (ThemeMode) -> Unit = {},
    hiRes: Boolean = false,
    onHiRes: (Boolean) -> Unit = {},
    autoReconnect: Boolean = true,
    onAutoReconnect: (Boolean) -> Unit = {},
    updateStatus: String = "",
    onCheckUpdates: () -> Unit = {},
    // Chromecast fix toggles (1.3.9, issue #9) — one kill switch per
    // fix, all ON by default; see cast/CastSessionLogic.Toggles.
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
    // Mid-session PTP watchdog (1.3.13) — Sonos PTP sessions only.
    ptpWatchdog: Boolean = true,
    onPtpWatchdog: (Boolean) -> Unit = {},
    // Volume-session re-rank (1.3.15, issue #11) — one kill switch.
    volumeReRank: Boolean = true,
    onVolumeReRank: (Boolean) -> Unit = {},
    // Legacy AVR session v2 (1.3.20, issue #14 round 3) — gated
    // three-attempt ladder for old Denon/Pioneer-class receivers.
    legacyAvrV2: Boolean = true,
    onLegacyAvrV2: (Boolean) -> Unit = {},
    // Follow speaker address changes (1.3.18, issue #11) — live
    // re-resolve + moved-device eviction kill switch, default ON.
    followAddressChanges: Boolean = true,
    onFollowAddressChanges: (Boolean) -> Unit = {},
    // Per-speaker lip-sync trim (1.3.17, issue #8): bipolar
    // ±500 ms sync-mapping offset, persisted per speaker like
    // volume. Values keyed by Speaker.key; absent = 0 (off).
    lipSyncSpeakers: List<Speaker> = emptyList(),
    lipSyncValues: Map<String, Int> = emptyMap(),
    onLipSyncChange: (Speaker, Int) -> Unit = { _, _ -> },
) {
    // The per-app list lives on its own screen: it can hold hundreds
    // of apps and used to push every setting below it out of reach.
    var pickingApps by rememberSaveable { mutableStateOf(false) }
    // Hoisted so coming back from the picker keeps the scroll position.
    val listState = rememberLazyListState()
    BackHandler(enabled = pickingApps) { pickingApps = false }
    if (pickingApps) {
        CaptureAppsScreen(
            apps = apps,
            selectedApps = selectedApps,
            onToggleApp = onToggleApp,
            onCaptureAllApps = onCaptureAllApps,
            onBack = { pickingApps = false },
        )
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // --- EQ ------------------------------------------------------
        item {
            Text(
                "Equalizer",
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        for (preset in Eq.PRESETS) {
                            val selected = preset.preampDb == eqPreamp &&
                                preset.gains.indices.all { preset.gains[it] == eqGains[it] }
                            FilterChip(
                                selected = selected,
                                onClick = { onEqChange(preset.gains.copyOf(), preset.preampDb) },
                                label = { Text(preset.name) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    for (band in 0 until DspProcessor.BAND_COUNT) {
                        EqBandRow(
                            label = freqLabel(DspProcessor.BAND_FREQS[band]),
                            db = eqGains[band],
                            onChange = { db ->
                                val g = eqGains.copyOf()
                                g[band] = db
                                onEqChange(g, eqPreamp)
                            },
                        )
                    }
                    EqBandRow(
                        label = "Preamp",
                        db = eqPreamp,
                        onChange = { db -> onEqChange(eqGains.copyOf(), db) },
                    )
                    Text(
                        "Shapes the sound on every speaker, live. Applies to " +
                            "AirPlay, DLNA and Chromecast alike (it runs on the " +
                            "phone's captured audio).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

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
                    if (!metaAccessGranted) {
                        Text(
                            "Speakers can show the song title, artist and album " +
                                "art — Android asks you to allow notification " +
                                "access once so Airvia can read what's playing.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = onGrantMetaAccess) {
                            Text("Allow notification access")
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "The same access also lets Airvia take the " +
                                "volume buttons back automatically when " +
                                "another app's session goes quiet mid-cast. " +
                                "Without it, use \"Take volume control\" in " +
                                "the notification or speaker picker.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (nowPlaying != null) {
                        Text(
                            nowPlaying.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            listOf(nowPlaying.artist, nowPlaying.album)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                                .ifEmpty { "—" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "This is what your AirPlay speakers display.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            "Nothing playing right now. Start music in any app " +
                                "and its title and artwork will appear on the speaker.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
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
                    Button(onClick = { pickingApps = true }) { Text("Choose apps") }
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

        // --- Volume control: opt-in volume-key fallback ------------------
        item {
            Text(
                "Volume control",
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
                        "Volume buttons not changing the speaker's volume? " +
                            "Give Airvia accessibility permission.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tap Accessibility, then Downloaded apps → " +
                            "Airvia volume buttons → turn on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when {
                                keyServiceEnabled -> "Enabled"
                                keyServiceStuck -> "Not running"
                                else -> "Disabled"
                            },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (keyServiceEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        // Hidden for now: forgets what Airvia detected
                        // about this phone (keyLeakAt / keyRoutedAt).
                        if (SHOW_KEY_RESET && (keyLeakAt > 0L || keyRoutedAt > 0L)) {
                            TextButton(onClick = onResetKeyCheck) { Text("Reset") }
                            Spacer(Modifier.width(4.dp))
                        }
                        Button(onClick = onOpenKeyService) { Text("Accessibility") }
                    }
                    if (keyServiceStuck) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Stopped by the system. Turn Airvia volume buttons off and on again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Stops working after a while? Allow Airvia to run in the background.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (batteryExempt) "Allowed in background" else "Not allowed in background",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (batteryExempt) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (batteryExempt) {
                            OutlinedButton(onClick = onBatteryRevoke) { Text("Revoke") }
                        } else {
                            OutlinedButton(onClick = onBatteryExempt) { Text("Allow") }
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

        // --- Chromecast fixes (1.3.9, issue #9) ----------------------
        item {
            Text(
                "Chromecast fixes",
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
                        "One switch per fix from the 1.3.9 Chromecast repair. " +
                            "All on is the fixed behaviour. If a Chromecast " +
                            "still won't connect, turn them off one at a time " +
                            "and tap again after each — the one that fixes it " +
                            "names the culprit. Order: keep discovering, async " +
                            "setup, media-client wait, one entry per device, " +
                            "end stuck sessions last.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    CastFixRow(
                        "End stuck sessions",
                        "If a Chromecast connect hangs, end the half-started " +
                            "session so the next tap starts clean instead of " +
                            "failing instantly.",
                        castFixEndZombie, onCastFixEndZombie,
                    )
                    CastFixRow(
                        "Wait for the media client",
                        "After a session starts, wait up to 5 s for its media " +
                            "client before giving up.",
                        castFixWaitForClient, onCastFixWaitForClient,
                    )
                    CastFixRow(
                        "Async Cast setup",
                        "Initialise the Cast framework the way Google " +
                            "documents it, once at startup, instead of lazily " +
                            "on first tap.",
                        castFixAsyncInit, onCastFixAsyncInit,
                    )
                    CastFixRow(
                        "One entry per device",
                        "List each Chromecast once, keyed by its stable " +
                            "device id, instead of once per route.",
                        castFixDedupeByDeviceId, onCastFixDedupeByDeviceId,
                    )
                    CastFixRow(
                        "Keep discovering while casting",
                        "Keep Cast discovery running while the cast service " +
                            "lives, so routes don't vanish between taps.",
                        castFixStandingDiscovery, onCastFixStandingDiscovery,
                    )
                    CastFixRow(
                        "Strict main-thread hops",
                        "Fail a connect fast with the hop's name when the " +
                            "main thread doesn't answer in 10 s, instead of " +
                            "hanging 20 s.",
                        castFixMainHopTimeout, onCastFixMainHopTimeout,
                    )
                }
            }
        }

        // --- Sonos PTP watchdog (1.3.13) ------------------------------
        item {
            Text(
                "Sonos PTP timing",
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
                        "Sonos speakers need PTP timing. If a Sonos goes " +
                            "silent mid-song, the watchdog ends the PTP " +
                            "session and retries it as NTP, then AirPlay 1. " +
                            "Only Sonos PTP sessions are affected — HomePod, " +
                            "Apple TV and shairport-sync stay on NTP and " +
                            "never see this.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    CastFixRow(
                        "PTP watchdog fallback",
                        "If a Sonos stops answering PTP timing for 5 s, " +
                            "fall back to NTP, then AirPlay 1, instead of " +
                            "streaming silence.",
                        ptpWatchdog, onPtpWatchdog,
                    )
                    Spacer(Modifier.height(8.dp))
                    CastFixRow(
                        "Follow speaker address changes",
                        "If a speaker's network address changes " +
                            "(router reassigns it), reconnect and " +
                            "the speaker list follow it to the new " +
                            "address instead of dialing the old one.",
                        followAddressChanges, onFollowAddressChanges,
                    )
                    Spacer(Modifier.height(8.dp))
                    CastFixRow(
                        "Volume re-rank",
                        "While another app is playing, briefly re-bump " +
                            "Airvia's volume session to the top every " +
                            "20 s so the hardware volume keys keep " +
                            "reaching the speaker instead of the phone.",
                        volumeReRank, onVolumeReRank,
                    )
                }
            }
        }

        // --- Legacy AVR session v2 (1.3.20, issue #14) ----------------
        item {
            Text(
                "Old AirPlay receivers",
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
                    CastFixRow(
                        "Legacy AVR session v2",
                        "For old Denon/Pioneer-class AirPlay 1 receivers " +
                            "that never answer RECORD: try the legacy " +
                            "session without auth-setup first (audio " +
                            "starts even if RECORD stays silent), then " +
                            "with auth-setup, then encrypted. Only the " +
                            "exact old-receiver signature is affected. " +
                            "Off restores the previous session exactly.",
                        legacyAvrV2, onLegacyAvrV2,
                    )
                }
            }
        }

        // --- Lip-sync trim (1.3.17, issue #8) -------------------------
        item {
            Text(
                "Lip-sync",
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
                        "Line a speaker up with video or with another " +
                            "speaker. Negative pulls its audio earlier, " +
                            "positive delays it. AirPlay buffers about " +
                            "1.5 s, so this trims the gap — it can't " +
                            "remove it entirely. 0 is off. Applies live " +
                            "while casting and is remembered per speaker.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (lipSyncSpeakers.isEmpty()) {
                        Text(
                            "No AirPlay speakers found yet — they appear " +
                                "here once discovered.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        for (sp in lipSyncSpeakers) {
                            LipSyncRow(
                                name = sp.name,
                                ms = lipSyncValues[sp.key] ?: 0,
                                onChange = { ms -> onLipSyncChange(sp, ms) },
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun CastFixRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun LipSyncRow(name: String, ms: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.width(110.dp),
        )
        Slider(
            value = ms.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = LipSync.MIN_MS.toFloat()..LipSync.MAX_MS.toFloat(),
            // 10 ms steps across ±500 ms, like CenturyPlay's slider.
            steps = (LipSync.MAX_MS - LipSync.MIN_MS) / LipSync.STEP_MS - 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            when {
                ms > 0 -> "+$ms ms"
                ms < 0 -> "$ms ms"
                else -> "0 ms"
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.width(64.dp),
        )
    }
}

@Composable
private fun EqBandRow(label: String, db: Double, onChange: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.width(76.dp),
        )
        Slider(
            value = db.toFloat(),
            onValueChange = { onChange(it.toDouble()) },
            valueRange = -12f..12f,
            steps = 23,
            modifier = Modifier.weight(1f),
        )
        Text(
            (if (db > 0) "+" else "") + "%.0f dB".format(db),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.width(52.dp),
        )
    }
}

private fun freqLabel(hz: Int): String =
    if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"

/** Shows the volume-control "Reset" button (detection reset). Hidden
 *  for now; the code path stays. */
private const val SHOW_KEY_RESET = false

/**
 * Full-screen per-app capture picker (opened from the Tune tab's
 * "Capture from" card). Search filters by app name or package name;
 * filtering never changes the selection. Back (system or arrow)
 * returns to the Tune tab.
 */
@Composable
private fun CaptureAppsScreen(
    apps: List<AppEntry>,
    selectedApps: Set<String>,
    onToggleApp: (String, Boolean) -> Unit,
    onCaptureAllApps: () -> Unit,
    onBack: () -> Unit,
) {
    var appQuery by remember { mutableStateOf("") }
    val shownApps = filterApps(apps, appQuery)
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "Capture from",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (selectedApps.isEmpty()) "All apps — tick apps to limit the cast"
                    else "${selectedApps.size} app(s) selected · next cast",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selectedApps.isNotEmpty()) {
                TextButton(onClick = onCaptureAllApps) { Text("All apps") }
            }
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
        ) {
            item {
                OutlinedTextField(
                    value = appQuery,
                    onValueChange = { appQuery = it },
                    label = {
                        Text(
                            "Search apps",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }
            if (appQuery.isNotBlank() && shownApps.isEmpty()) {
                item {
                    Text(
                        "No apps match your search.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(shownApps, key = { it.packageName }) { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = app.packageName in selectedApps,
                        onCheckedChange = { checked -> onToggleApp(app.packageName, checked) },
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            app.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
