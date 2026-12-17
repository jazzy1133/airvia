package com.opus.airvia

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * One speaker in the Cast list. User mode shows only the speaker's name,
 * its kind and a status chip; developer mode adds host:port, protocol and
 * pairing detail. All configuration lives behind the single overflow menu.
 */
@Composable
fun SpeakerCard(
    speaker: Speaker,
    status: SpeakerStatus,
    active: Boolean,
    devMode: Boolean,
    audible: Boolean,
    volumePct: Int,
    protocol: String?,
    protocolPref: ProtocolPref,
    hasPairing: Boolean,
    muted: Boolean,
    onCast: () -> Unit,
    onStop: () -> Unit,
    onVolume: (Int) -> Unit,
    onMute: () -> Unit,
    onSpeakerOptions: () -> Unit,
    onPairWithPin: () -> Unit,
    onProtocolPref: (ProtocolPref) -> Unit,
    onForgetPairing: () -> Unit,
    onDoctor: () -> Unit,
) {
    val connecting = status.kind == StatusKind.CONNECTING
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    // User mode: roomier card, soft gradient behind the active speaker.
    val shape = RoundedCornerShape(if (devMode) 20.dp else 24.dp)
    val glow = !devMode && active
    val container = if (glow) {
        Color.Transparent
    } else if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    // Card(onClick) gives proper button semantics, ripple and a11y action;
    // disabled colors match so the active card doesn't look dimmed.
    Card(
        onClick = onCast,
        enabled = !active,
        modifier = Modifier
            .fillMaxWidth()
            .let {
                if (glow) it.background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    ),
                    shape,
                ) else it
            },
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = container,
            disabledContainerColor = container,
            disabledContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(Modifier.padding(if (devMode) 16.dp else 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // No speaker glyph on idle cards; the live speaker shows
                // the jumping bars here (resting when the audio is silent).
                if (status.kind == StatusKind.CONNECTED) {
                    Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) {
                        EqualizerBars(animate = audible)
                    }
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        speaker.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    if (!devMode && status.kind == StatusKind.CONNECTED) {
                        // ✓ AirPlay 2: connection state and live protocol in one pill.
                        Spacer(Modifier.height(4.dp))
                        StatusChip(
                            status = status,
                            devMode = false,
                            label = protocol?.takeIf { it.isNotEmpty() },
                        )
                    }
                    subtitle(speaker, devMode, active, protocol, hasPairing)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                when {
                    connecting -> CircularProgressIndicator(
                        modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp,
                    )
                    active -> TextButton(onClick = onStop) { Text("Stop") }
                    else -> Button(onClick = onCast) {
                        Icon(
                            Icons.Filled.PlayArrow, contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Cast")
                    }
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Options for ${speaker.name}")
                    }
                    SpeakerMenu(
                        expanded = menuOpen,
                        onDismiss = { menuOpen = false },
                        speaker = speaker,
                        devMode = devMode,
                        protocolPref = protocolPref,
                        hasPairing = hasPairing,
                        onSpeakerOptions = onSpeakerOptions,
                        onPairWithPin = onPairWithPin,
                        onProtocolPref = onProtocolPref,
                        onForgetPairing = onForgetPairing,
                        onDoctor = onDoctor,
                    )
                }
            }
            // "Connected" is implied by the bars, Stop and the slider; the
            // chip is only for transient and problem states.
            if (status.kind != StatusKind.IDLE && status.kind != StatusKind.CONNECTED) {
                Spacer(Modifier.height(8.dp))
                StatusChip(
                    status = status,
                    devMode = devMode,
                    onClick = when (status.kind) {
                        StatusKind.NEEDS_PIN -> onPairWithPin
                        StatusKind.CONSENT_DENIED, StatusKind.FAILED -> onCast
                        else -> null
                    },
                )
            }
            if (active && !connecting) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Tap the left (quiet) speaker to mute / unmute this
                    // speaker only; the track keeps playing. Muted = red.
                    // 48 dp minimum touch target (Material guideline).
                    IconButton(onClick = onMute, modifier = Modifier.size(48.dp)) {
                        VolumeDownIcon(
                            contentDescription =
                                if (muted) "Unmute ${speaker.name}" else "Mute ${speaker.name}",
                            tint = if (muted) MaterialTheme.colorScheme.error
                            else LocalContentColor.current,
                        )
                    }
                    // Local drag state (1.3.1): while the finger is down the
                    // slider renders the FINGER's value, not the engine-polled
                    // one; the finish commits, then external changes (keys,
                    // notification) own the thumb again.
                    var dragVolume by remember(speaker.key) {
                        mutableStateOf<Float?>(null)
                    }
                    Slider(
                        value = dragVolume ?: volumePct.toFloat(),
                        onValueChange = { v ->
                            dragVolume = v
                            onVolume(v.toInt())
                        },
                        onValueChangeFinished = {
                            dragVolume?.let { onVolume(it.toInt()) }
                            dragVolume = null
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .padding(horizontal = 10.dp)
                            .semantics { contentDescription = "Volume for ${speaker.name}" },
                    )
                    VolumeUpIcon(contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (muted) "Muted" else "$volumePct%",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (muted) MaterialTheme.colorScheme.error
                        else Color.Unspecified,
                        modifier = Modifier.width(52.dp),
                    )
                }
            }
        }
    }
}

private fun subtitle(
    speaker: Speaker,
    devMode: Boolean,
    active: Boolean,
    protocol: String?,
    hasPairing: Boolean,
): String? {
    val kind = when (speaker.kind) {
        SpeakerKind.AIRPLAY -> if (devMode) "${speaker.host}:${speaker.port}" else "AirPlay"
        SpeakerKind.DLNA -> "DLNA / Sonos"
        SpeakerKind.CHROMECAST -> "Chromecast"
    }
    // User mode: the live protocol is shown in the status pill while
    // connected; there is nothing to say on idle cards.
    if (!devMode) return null
    return kind + when {
        active && !protocol.isNullOrEmpty() -> " · $protocol"
        !active && speaker.kind == SpeakerKind.AIRPLAY && hasPairing -> " · Paired"
        else -> ""
    }
}

/** Colored, icon-led status pill (never color alone). */
@Composable
fun StatusChip(
    status: SpeakerStatus,
    devMode: Boolean,
    onClick: (() -> Unit)? = null,
    label: String? = null,
) {
    val sc = LocalStatusColors.current
    val cs = MaterialTheme.colorScheme
    val (container, content) = when (status.kind) {
        StatusKind.CONNECTED -> sc.successContainer to sc.success
        StatusKind.CONNECTING, StatusKind.RECONNECTING, StatusKind.NEEDS_PIN ->
            sc.warningContainer to sc.warning
        StatusKind.CONSENT_DENIED, StatusKind.FAILED ->
            cs.errorContainer to cs.onErrorContainer
        StatusKind.IDLE -> Color.Transparent to cs.onSurfaceVariant
    }
    val icon: ImageVector? = when (status.kind) {
        StatusKind.CONNECTED -> Icons.Filled.Check
        StatusKind.RECONNECTING -> Icons.Filled.Refresh
        StatusKind.NEEDS_PIN -> Icons.Filled.Lock
        StatusKind.CONSENT_DENIED, StatusKind.FAILED -> Icons.Filled.Warning
        else -> null
    }
    val spinner = status.kind == StatusKind.CONNECTING
    Column {
        Row(
            modifier = Modifier
                .let { if (onClick != null) it.minimumInteractiveComponentSize() else it }
                .clip(RoundedCornerShape(50))
                .background(container)
                .let {
                    if (onClick != null) it.clickable(role = Role.Button) { onClick() } else it
                }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (spinner) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = content,
                )
            } else if (icon != null) {
                Icon(icon, null, tint = content, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(
                label ?: StatusResolver.userLabel(status.kind),
                style = MaterialTheme.typography.labelMedium,
                color = content,
            )
        }
        val extra = if (devMode) status.detail else StatusResolver.userHint(status.kind)
        if (!extra.isNullOrEmpty()) {
            Text(
                extra,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** The single per-speaker menu: sound options and connection options. */
@Composable
private fun SpeakerMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    speaker: Speaker,
    devMode: Boolean,
    protocolPref: ProtocolPref,
    hasPairing: Boolean,
    onSpeakerOptions: () -> Unit,
    onPairWithPin: () -> Unit,
    onProtocolPref: (ProtocolPref) -> Unit,
    onForgetPairing: () -> Unit,
    onDoctor: () -> Unit,
) {
    val airplay = speaker.kind == SpeakerKind.AIRPLAY
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("Speaker options (EQ, delay, max volume)") },
            onClick = { onDismiss(); onSpeakerOptions() },
        )
        if (airplay) {
            DropdownMenuItem(
                text = { Text(if (hasPairing) "Pair with PIN ✓ (saved)" else "Pair with PIN") },
                onClick = { onDismiss(); onPairWithPin() },
            )
            if (hasPairing) {
                DropdownMenuItem(
                    text = { Text("Forget pairing") },
                    onClick = { onDismiss(); onForgetPairing() },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        "Connection",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClick = {},
                enabled = false,
            )
            for (pref in ProtocolPref.values()) {
                DropdownMenuItem(
                    text = {
                        Text(
                            (if (pref == protocolPref) "✓ " else "    ") +
                                when (pref) {
                                    ProtocolPref.AUTO -> "Auto (recommended)"
                                    ProtocolPref.AP2 -> "AirPlay 2 first"
                                    ProtocolPref.RAOP -> "AirPlay 1 first"
                                },
                        )
                    },
                    onClick = { onDismiss(); onProtocolPref(pref) },
                )
            }
            if (hasPairing) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (protocolPref == ProtocolPref.AUTO) {
                                "PIN pairing saved — Auto uses AirPlay 2 (verified) first"
                            } else {
                                "Your choice connects first; the saved pairing is the AirPlay 2 fallback"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    onClick = {},
                    enabled = false,
                )
            }
        }
        if (airplay && devMode) {
            DropdownMenuItem(
                text = { Text("Speaker Doctor") },
                onClick = { onDismiss(); onDoctor() },
            )
        }
    }
}
