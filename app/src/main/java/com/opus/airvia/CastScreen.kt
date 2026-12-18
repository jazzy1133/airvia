package com.opus.airvia

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** The Cast tab: now-casting card, speaker list, IP connect. */
@Composable
fun CastScreen(
    castState: CastEngine.State,
    activeSpeakers: List<Speaker>,
    castError: String?,
    sessionStates: Map<String, CastEngine.State>,
    sessionVolumes: Map<String, Int>,
    sessionProtocols: Map<String, String>,
    mutedSpeakers: Map<String, Boolean> = emptyMap(),
    speakers: List<Speaker>,
    scanning: Boolean,
    hostInput: String,
    portInput: String,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onCast: (Speaker) -> Unit,
    onPairWithPin: (Speaker) -> Unit,
    protocolPrefs: Map<String, ProtocolPref> = emptyMap(),
    pairings: Map<String, Boolean> = emptyMap(),
    onProtocolPref: (Speaker, ProtocolPref) -> Unit = { _, _ -> },
    onSpeakerOptions: (Speaker) -> Unit = {},
    onDoctor: (Speaker) -> Unit = {},
    onStopSpeaker: (Speaker) -> Unit,
    onStopAll: () -> Unit,
    onRescan: () -> Unit,
    onVolumeSpeaker: (Speaker, Int) -> Unit,
    onMuteSpeaker: (Speaker) -> Unit = {},
    lastSpeaker: Speaker?,
    devMode: Boolean = false,
    audible: Boolean = true,
    statuses: Map<String, SpeakerStatus> = emptyMap(),
    onForgetPairing: (Speaker) -> Unit = {},
    nowPlaying: NowPlayingInfo? = null,
    sleepMinutes: Int = 0,
    sleepRemainingMin: Int = 0,
    onSleepTimer: (Int) -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        if (castState != CastEngine.State.IDLE) {
            item {
                NowCastingCard(
                    nowPlaying = nowPlaying,
                    state = castState,
                    activeSpeakers = activeSpeakers,
                    protocols = sessionProtocols,
                    error = if (devMode) castError else castError?.let {
                        StatusResolver.userHint(StatusKind.FAILED)
                    },
                    onStopAll = onStopAll,
                    onDismissError = onStopAll,
                    audible = audible,
                    sleepMinutes = sleepMinutes,
                    sleepRemainingMin = sleepRemainingMin,
                    onSleepTimer = onSleepTimer,
                )
            }
        }

        if (castState == CastEngine.State.IDLE && lastSpeaker != null) {
            item {
                ReconnectCard(speaker = lastSpeaker, onCast = { onCast(lastSpeaker) })
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Speakers",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                if (scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                IconButton(onClick = onRescan) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Rescan")
                }
            }
        }

        if (speakers.isEmpty()) {
            item { EmptySpeakersCard(scanning, onRescan) }
        } else {
            items(speakers, key = { it.key }) { sp ->
                val sState = sessionStates[sp.key]
                SpeakerCard(
                    speaker = sp,
                    status = statuses[sp.key] ?: SpeakerStatus(StatusKind.IDLE),
                    active = sState == CastEngine.State.STREAMING ||
                        sState == CastEngine.State.CONNECTING,
                    devMode = devMode,
                    audible = audible,
                    volumePct = sessionVolumes[sp.key] ?: 100,
                    protocol = sessionProtocols[sp.key],
                    protocolPref = protocolPrefs[sp.key] ?: ProtocolPref.AUTO,
                    hasPairing = pairings[sp.key] ?: false,
                    muted = mutedSpeakers[sp.key] ?: false,
                    onCast = { onCast(sp) },
                    onStop = { onStopSpeaker(sp) },
                    onVolume = { onVolumeSpeaker(sp, it) },
                    onMute = { onMuteSpeaker(sp) },
                    onSpeakerOptions = { onSpeakerOptions(sp) },
                    onPairWithPin = { onPairWithPin(sp) },
                    onProtocolPref = { onProtocolPref(sp, it) },
                    onForgetPairing = { onForgetPairing(sp) },
                    onDoctor = { onDoctor(sp) },
                )
            }
        }

        if (devMode) item {
            IpConnectCard(
                hostInput = hostInput,
                portInput = portInput,
                onHostChange = onHostChange,
                onPortChange = onPortChange,
                onConnect = {
                    val host = hostInput.trim()
                    if (host.isNotEmpty()) {
                        onCast(Speaker(host, host, portInput.toIntOrNull() ?: 7000))
                    }
                },
            )
        }

        item {
            Text(
                if (devMode) {
                    "Android only lets apps capture audio that allows it — some apps " +
                        "and DRM content stay silent (a platform rule every caster has). " +
                        "AirPlay adds a second or so of delay: made for music and " +
                        "podcasts, not lip-sync video. Multi-speaker playback is " +
                        "near-synchronized, not sample-exact."
                } else {
                    "Some apps and protected content can't be shared and will stay " +
                        "silent. Best for music and podcasts, not video."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
@OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)
private fun NowCastingCard(
    nowPlaying: NowPlayingInfo?,
    state: CastEngine.State,
    activeSpeakers: List<Speaker>,
    protocols: Map<String, String>,
    error: String?,
    onStopAll: () -> Unit,
    onDismissError: () -> Unit,
    audible: Boolean,
    sleepMinutes: Int,
    sleepRemainingMin: Int,
    onSleepTimer: (Int) -> Unit,
) {
    var timerOpen by rememberSaveable { mutableStateOf(false) }
    val armed = sleepMinutes > 0
    if (timerOpen) {
        SleepTimerDialog(
            selectedMinutes = sleepMinutes,
            remainingMin = sleepRemainingMin,
            onSelect = onSleepTimer,
            onDismiss = { timerOpen = false },
        )
    }
    val isError = state == CastEngine.State.ERROR
    // Text on the tinted card must use its matching "on" color (contrast).
    val onCard = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            },
        ),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state == CastEngine.State.STREAMING) {
                    EqualizerBars(animate = audible)
                } else if (state == CastEngine.State.CONNECTING) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                } else {
                    SpeakerIcon(modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // Current track replaces "Casting all audio"; a long
                    // title scrolls (marquee) so it can be read in full.
                    val track = nowPlaying?.takeIf { it.title.isNotBlank() }?.let {
                        if (it.artist.isBlank()) it.title else "${it.title} — ${it.artist}"
                    }
                    Text(
                        when (state) {
                            CastEngine.State.CONNECTING -> "Connecting…"
                            CastEngine.State.STREAMING ->
                                if (activeSpeakers.size > 1) {
                                    "Casting to ${activeSpeakers.size} speakers"
                                } else {
                                    track ?: "Casting all audio"
                                }
                            CastEngine.State.ERROR -> "Couldn't cast"
                            CastEngine.State.IDLE -> ""
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(
                            iterations = if (rememberReduceMotion()) 0 else Int.MAX_VALUE,
                        ),
                    )
                    Text(
                        activeSpeakers.joinToString("  ·  ") { sp ->
                            val proto = protocols[sp.key]
                            if (proto.isNullOrEmpty()) sp.name else "${sp.name} ($proto)"
                        }.ifEmpty { error ?: "" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = onCard,
                    )
                }
            }
            if (isError && error != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            if (!isError) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Each speaker has its own volume — use its card below. " +
                        "While casting, the phone's side buttons step every " +
                        "speaker together, even from the lock screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = onCard,
                )
            }
            Spacer(Modifier.height(12.dp))
            // Actions live on their own row so the title keeps the full
            // header width. Stop is outlined in the card's own "on" colour:
            // no red-on-teal; error colour stays reserved for errors.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isError) {
                    if (armed) {
                        Text(
                            "$sleepRemainingMin min",
                            style = MaterialTheme.typography.labelMedium,
                            color = onCard,
                        )
                    }
                    IconButton(onClick = { timerOpen = true }) {
                        TimerIcon(
                            tint = onCard,
                            contentDescription = if (armed) {
                                "Sleep timer, $sleepRemainingMin minutes left"
                            } else {
                                "Sleep timer"
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (isError) {
                    TextButton(
                        onClick = onDismissError,
                        colors = ButtonDefaults.textButtonColors(contentColor = onCard),
                    ) { Text("Dismiss") }
                } else {
                    OutlinedButton(
                        onClick = onStopAll,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = onCard),
                        border = BorderStroke(1.dp, onCard),
                    ) {
                        StopIcon(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop all")
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepTimerDialog(
    selectedMinutes: Int,
    remainingMin: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var choice by rememberSaveable { mutableStateOf(selectedMinutes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column {
                Text(
                    if (selectedMinutes > 0) {
                        "Casting stops in $remainingMin min."
                    } else {
                        "Stop casting automatically after:"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                for (m in listOf(0, 15, 30, 45, 60, 90)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = choice == m,
                                role = Role.RadioButton,
                                onClick = { choice = m },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == m, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (m == 0) "Off" else "$m min",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(choice); onDismiss() }) { Text("Set") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Little bars dancing while audio is audible; resting still when silent. */
@Composable
internal fun EqualizerBars(animate: Boolean = true) {
    if (animate && !rememberReduceMotion()) AnimatedBars() else RestingBars()
}

/** True when the user turned system animations off (reduce motion). */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember {
        android.provider.Settings.Global.getFloat(
            ctx.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

@Composable
private fun RestingBars() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(22.dp),
    ) {
        for (i in 0..3) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f)),
            )
        }
    }
}

@Composable
private fun AnimatedBars() {
    val transition = rememberInfiniteTransition(label = "eq")
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(22.dp),
    ) {
        for (i in 0..3) {
            val f by transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 420 + i * 130),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "bar$i",
            )
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height((6 + 14 * f).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onPrimaryContainer),
            )
        }
    }
}

@Composable
private fun EmptySpeakersCard(scanning: Boolean, onRescan: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                SpeakerIcon(
                    modifier = Modifier.size(30.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (scanning) "Looking for speakers…" else "No speakers found",
                style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Make sure the speaker is on and on the same Wi-Fi as this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (!scanning) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onRescan) { Text("Scan again") }
            }
        }
    }
}

@Composable
private fun ReconnectCard(speaker: Speaker, onCast: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpeakerIcon(tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Jump back in",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    speaker.name,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Button(
                onClick = onCast,
                modifier = Modifier.semantics { contentDescription = "Cast to ${speaker.name}" },
            ) { Text("Cast") }
        }
    }
}

@Composable
private fun IpConnectCard(
    hostInput: String,
    portInput: String,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onConnect: () -> Unit,
) {
    val hostTrim = hostInput.trim()
    val hostBad = hostTrim.isNotEmpty() && !isValidHost(hostTrim)
    val portBad = portInput.isNotEmpty() && (portInput.toIntOrNull()?.let { it in 1..65535 } != true)
    val canConnect = hostTrim.isNotEmpty() && !hostBad && !portBad
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Connect by IP (AirPlay)",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = onHostChange,
                    label = { Text("Speaker IP") },
                    placeholder = { Text("10.0.0.148") },
                    isError = hostBad,
                    supportingText = if (hostBad) {
                        { Text("Enter an IP address or host name") }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.weight(2f),
                )
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = portInput,
                    onValueChange = onPortChange,
                    label = { Text("Port") },
                    isError = portBad,
                    supportingText = if (portBad) {
                        { Text("1–65535") }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (canConnect) onConnect() },
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onConnect,
                enabled = canConnect,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Connect")
            }
        }
    }
}

/** IPv4 address or a plain host name (letters, digits, dots, hyphens). */
private fun isValidHost(h: String): Boolean {
    val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(h)
    if (ipv4 != null) return ipv4.groupValues.drop(1).all { it.toInt() in 0..255 }
    return Regex("""^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$""").matches(h)
}
