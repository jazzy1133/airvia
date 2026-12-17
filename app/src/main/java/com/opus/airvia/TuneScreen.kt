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
 * The Tune tab: 5-band EQ + preamp (applied live to the cast stream).
 * App-level options (capture picker, appearance, updates…) live in
 * SettingsScreen.kt.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TuneScreen(
    eqGains: DoubleArray,
    eqPreamp: Double,
    onEqChange: (DoubleArray, Double) -> Unit,
) {
    LazyColumn(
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

        item { Spacer(Modifier.height(8.dp)) }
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
