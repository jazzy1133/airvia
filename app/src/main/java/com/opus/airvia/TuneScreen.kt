package com.opus.airvia

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.abs
import kotlin.math.roundToInt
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** User-visible strings of the Tune screen (see SettingsText for why not R). */
internal object TuneText {
    const val title = "Equalizer"
    const val custom = "Custom"
    const val reset = "Reset"
    const val preamp = "Preamp"
    const val footer = "Shapes the sound on every speaker, live."
}

/**
 * The Tune tab: 5-band EQ + preamp (applied live to the cast stream).
 * App-level options (capture picker, appearance, updates…) live in
 * SettingsScreen.kt.
 */
@Composable
fun TuneScreen(
    eqGains: DoubleArray,
    eqPreamp: Double,
    onEqChange: (DoubleArray, Double) -> Unit,
    // Per-speaker lip-sync trim (1.3.17, issue #8): bipolar
    // ±500 ms sync-mapping offset, persisted per speaker like
    // volume. Values keyed by Speaker.key; absent = 0 (off).
    lipSyncSpeakers: List<Speaker> = emptyList(),
    lipSyncValues: Map<String, Int> = emptyMap(),
    onLipSyncChange: (Speaker, Int) -> Unit = { _, _ -> },
) {
    val active = Eq.PRESETS.firstOrNull { preset ->
        abs(preset.preampDb - eqPreamp) < 0.01 &&
            preset.gains.indices.all { abs(preset.gains[it] - eqGains[it]) < 0.01 }
    }
    val flat = Eq.PRESETS.first()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
    ) {
        item {
            Text(
                TuneText.title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        for (preset in Eq.PRESETS) {
                            val selected = preset === active
                            FilterChip(
                                selected = selected,
                                onClick = { onEqChange(preset.gains.copyOf(), preset.preampDb) },
                                label = { Text(preset.name) },
                                leadingIcon = if (selected) {
                                    {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else null,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    ) {
                        Text(
                            if (active == null) TuneText.custom else active.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { onEqChange(flat.gains.copyOf(), flat.preampDb) },
                            enabled = active !== flat,
                        ) { Text(TuneText.reset) }
                    }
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
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    EqBandRow(
                        label = TuneText.preamp,
                        db = eqPreamp,
                        onChange = { db -> onEqChange(eqGains.copyOf(), db) },
                    )
                    Text(
                        TuneText.footer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }
        // --- Lip-sync trim (1.3.17, issue #8) -------------------------
        item {
            Text(
                "Lip-sync",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    // Controls first, muted explanation last: same order as
                    // the equalizer card above.
                    if (lipSyncSpeakers.isEmpty()) {
                        Text(
                            "No AirPlay speakers found yet — they appear " +
                                "here once discovered.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    Text(
                        "Line a speaker up with video or with another " +
                            "speaker. Negative pulls its audio earlier, " +
                            "positive delays it. AirPlay buffers about " +
                            "1.5 s, so this trims the gap — it can't " +
                            "remove it entirely. 0 is off. Applies live " +
                            "while casting and is remembered per speaker.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun LipSyncRow(name: String, ms: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(110.dp),
        )
        // Centered on 0 (off); snaps to 10 ms without 100 tick marks.
        CenteredSlider(
            value = ms.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = LipSync.MIN_MS.toFloat()..LipSync.MAX_MS.toFloat(),
            step = LipSync.STEP_MS.toFloat(),
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = "Lip-sync for $name"
                    stateDescription = when {
                        ms > 0 -> "plus $ms milliseconds"
                        ms < 0 -> "minus ${-ms} milliseconds"
                        else -> "off"
                    }
                },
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
    val valueText = dbLabel(db)
    // Label, slider and value share one line; fixed label/value widths keep
    // every slider the same length and aligned.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.width(64.dp).clearAndSetSemantics {},
        )
        // Continuous track that snaps to whole dB: no 25 tick marks per row.
        CenteredSlider(
            value = db.toFloat(),
            onValueChange = { onChange(it.roundToInt().toDouble()) },
            valueRange = -12f..12f,
            step = 1f,
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                },
        )
        Text(
            valueText,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.width(56.dp).clearAndSetSemantics {},
        )
    }
}

private fun dbLabel(db: Double): String {
    val v = db.roundToInt()
    return when {
        v > 0 -> "+$v dB"
        v < 0 -> "\u2212${-v} dB"
        else -> "0 dB"
    }
}

private fun freqLabel(hz: Int): String =
    if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"
