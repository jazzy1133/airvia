package com.opus.airvia

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/** Equaliser and preamp. */
class DspProcessorTest {

    private fun sine(freq: Double, frames: Int, amp: Double = 10000.0): ShortArray {
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val v = (sin(2 * Math.PI * freq * i / 44100.0) * amp).toInt().toShort()
            out[2 * i] = v
            out[2 * i + 1] = v
        }
        return out
    }

    private fun rms(samples: ShortArray, fromFrame: Int): Double {
        var sum = 0.0
        var n = 0
        for (f in fromFrame until samples.size / 2) {
            val v = samples[2 * f].toDouble()
            sum += v * v
            n++
        }
        return sqrt(sum / n)
    }

    @Test
    fun zeroDbIsTransparent() {
        // Transparency with filters engaged but gains at 0 dB: preamp
        // 0.1 dB defeats the flat shortcut so the biquads run; expected
        // output is then the input scaled by exactly the preamp factor.
        val dsp = DspProcessor()
        dsp.setPreampDb(0.1)
        val input = sine(1000.0, 4410)
        val data = input.copyOf()
        dsp.process(data)
        val scale = Math.pow(10.0, 0.1 / 20.0)
        var maxDiff = 0
        for (i in input.indices) {
            val expected = (input[i] * scale).toInt()
            maxDiff = maxOf(maxDiff, abs(data[i] - expected))
        }
        assertTrue("dsp 0dB transparent (maxDiff $maxDiff)", maxDiff <= 3)
    }

    @Test
    fun bassBoostAmplifiesBass() {
        // +12 dB on the 60 Hz band amplifies a 60 Hz sine ~x4 at center.
        val dsp = DspProcessor()
        dsp.setBandGain(0, 12.0)
        val data = sine(60.0, 44100)
        val inRms = rms(data, 10000)
        dsp.process(data)
        val outRms = rms(data, 10000)
        val ratio = outRms / inRms
        assertTrue("dsp bass boost ratio ${"%.2f".format(ratio)}", ratio in 3.0..4.6)
    }

    @Test
    fun bassBoostSparesTreble() {
        // ...but leaves a 10 kHz sine almost alone.
        val dsp = DspProcessor()
        dsp.setBandGain(0, 12.0)
        val data = sine(10000.0, 44100)
        val inRms = rms(data, 10000)
        dsp.process(data)
        val ratio = rms(data, 10000) / inRms
        assertTrue("dsp bass boost spares treble (ratio ${"%.2f".format(ratio)})", ratio in 0.8..1.3)
    }

    @Test
    fun preampDoublesAmplitude() {
        // Preamp +6 dB doubles amplitude.
        val dsp = DspProcessor()
        dsp.setPreampDb(6.0)
        val data = sine(1000.0, 4410, 8000.0)
        val inRms = rms(data, 0)
        dsp.process(data)
        val ratio = rms(data, 0) / inRms
        assertTrue("dsp preamp x2 (ratio ${"%.2f".format(ratio)})", ratio in 1.9..2.1)
    }

    @Test
    fun boostClampsWithoutWrapping() {
        // Full-scale DC + boost + preamp clamps, never wraps sign.
        val dsp = DspProcessor()
        dsp.setBandGain(0, 12.0)
        dsp.setPreampDb(12.0)
        val data = ShortArray(8820) { 30000 }
        dsp.process(data)
        assertTrue("dsp clamps positive", data.all { it > 0 })
        val neg = ShortArray(8820) { -30000 }
        dsp.process(neg)
        assertTrue("dsp clamps negative", neg.all { it < 0 })
    }

    @Test
    fun extremeSettingsStayBounded() {
        // Random-ish gain thrash: output stays finite and bounded.
        val dsp = DspProcessor()
        val data = sine(440.0, 44100, 20000.0)
        for (b in 0 until DspProcessor.BAND_COUNT) {
            dsp.setBandGain(b, if (b % 2 == 0) 12.0 else -12.0)
        }
        dsp.process(data)
        assertTrue("dsp extreme settings bounded", data.all { it in -32768..32767 })
        assertTrue("dsp extreme settings bounded", data.any { it != 0.toShort() })
    }
}
