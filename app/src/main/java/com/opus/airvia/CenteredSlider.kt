package com.opus.airvia

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Stock Material 3 slider with the stock centered track: the fill runs from
 * the middle of [valueRange] out to the handle. Continuous (no tick marks);
 * [step] > 0 snaps the value to that increment.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CenteredSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    step: Float = 0f,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    // The state-based Slider is the only overload with a track slot; keep the
    // state in sync with the caller's value.
    val state = rememberSliderState(value = value, trackRange = valueRange)
    state.value = value
    Slider(
        state = state,
        onValueChange = { v -> onValueChange(if (step > 0f) (v / step).roundToInt() * step else v) },
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.heightIn(min = 48.dp),
        track = { s: SliderState -> SliderDefaults.CenteredTrack(s) },
    )
}
