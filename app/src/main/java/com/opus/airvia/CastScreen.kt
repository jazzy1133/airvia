package com.opus.airvia

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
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
            item { EmptySpeakersCard(scanning) }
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
) {
    val isError = state == CastEngine.State.ERROR
    // Text on the tinted card must use its matching "on" color (contrast).
    val onCard = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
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
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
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
                Button(
                    onClick = if (isError) onDismissError else onStopAll,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    StopIcon(modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isError) "Dismiss" else "Stop all")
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
        }
    }
}

/** Little bars dancing while audio is audible; resting still when silent. */
@Composable
internal fun EqualizerBars(animate: Boolean = true) {
    if (animate) AnimatedBars() else RestingBars()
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
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun EmptySpeakersCard(scanning: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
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
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Make sure the speaker is on and on the same Wi-Fi as this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReconnectCard(speaker: Speaker, onCast: () -> Unit) {
    Card(
        onClick = onCast,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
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
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Button(onClick = onCast) { Text("Cast") }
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Connect by IP (AirPlay)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = onHostChange,
                    label = { Text("Speaker IP") },
                    placeholder = { Text("10.0.0.148") },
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
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Button(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
                Text("Connect")
            }
        }
    }
}
