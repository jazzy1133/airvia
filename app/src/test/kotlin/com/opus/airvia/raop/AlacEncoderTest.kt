package com.opus.airvia.raop

import org.junit.Assert.assertEquals
import org.junit.Test

/** MSB-first bit reader over the encoded frame. */
private class BitReader(val b: ByteArray) {
    var pos = 0 // bit position
    fun read(n: Int): Long {
        var v = 0L
        for (i in 0 until n) {
            val byte = b[pos / 8].toInt() and 0xFF
            val bit = (byte shr (7 - (pos % 8))) and 1
            v = (v shl 1) or bit.toLong()
            pos++
        }
        return v
    }
}

/**
 * Unit tests for the RAOP verbatim ALAC encoder (Airvia 1.2.4 fix
 * round 3, issue #2): a stereo frame must be ONE CPE (channel-pair)
 * element with interleaved L/R samples — libshairplay's decoder reads
 * exactly one element per frame, so the old two-SCE framing decoded
 * the right channel as zeros (proven on the local rig).
 *
 * These tests parse the produced bitstream back: header fields, the
 * sample-count flag/count for short frames, interleaving order, the
 * ID_END terminator, and the exact encoded sizes (1412 B full frame).
 */
class AlacEncoderTest {

    @Test
    fun frameConstants() {
        assertEquals("FRAME_BYTES is 1412", 1412, AlacEncoder.FRAME_BYTES)
        assertEquals("FRAME_SAMPLES is 352", 352, AlacEncoder.FRAME_SAMPLES)
    }

    @Test
    fun fullFrameHoldsInterleavedPairs() {
        val left = ShortArray(352) { (it * 37 - 6000).toShort() }
        val right = ShortArray(352) { (9000 - it * 53).toShort() }
        left[0] = -32768; left[1] = 32767; right[0] = 32767; right[1] = -32768
        val frame = AlacEncoder.encodeFrame(left, right)
        assertEquals("full frame is exactly 1412 bytes", 1412, frame.size)

        val r = BitReader(frame)
        assertEquals("element tag is 1 (CPE)", 1L, r.read(3))
        assertEquals("element instance is 0", 0L, r.read(4))
        assertEquals("12 header bits are 0", 0L, r.read(12))
        assertEquals("sample-count flag is 0 for full frame", 0L, r.read(1))
        assertEquals("extra bits are 0", 0L, r.read(2))
        assertEquals("escape bit is 1 (verbatim)", 1L, r.read(1))
        for (i in 0 until 352) {
            assertEquals("352 L/R pairs interleaved verbatim, in order", left[i], r.read(16).toInt().toShort())
            assertEquals("352 L/R pairs interleaved verbatim, in order", right[i], r.read(16).toInt().toShort())
        }
        assertEquals("ID_END tag (7) follows the samples", 7L, r.read(3))
        assertEquals("bit count consumed rounds up to 1412 bytes", 1412, (r.pos + 7) / 8)
    }

    @Test
    fun silenceEncodesAsZeroSamples() {
        val zeros = AlacEncoder.encodeFrame(ShortArray(352), ShortArray(352))
        assertEquals("silent full frame is 1412 bytes", 1412, zeros.size)
        val zr = BitReader(zeros)
        zr.read(23)
        for (i in 0 until 352 * 2) assertEquals("silent frame samples are all zero", 0L, zr.read(16))
    }

    @Test
    fun shortFrameCarriesSampleCount() {
        val count = 100
        val sl = ShortArray(count) { (it * 111 - 3000).toShort() }
        val sr = ShortArray(count) { (it * 77 + 1234).toShort() }
        val short = AlacEncoder.encodeFrame(sl, sr, count)
        assertEquals("short frame (100) is 408 bytes", 408, short.size)
        val q = BitReader(short)
        assertEquals("short: tag is CPE", 1L, q.read(3))
        assertEquals("short: instance is 0", 0L, q.read(4))
        q.read(12)
        assertEquals("short: sample-count flag is 1", 1L, q.read(1))
        q.read(2)
        assertEquals("short: escape bit is 1", 1L, q.read(1))
        assertEquals("short: 32-bit count is 100", 100L, q.read(32))
        for (i in 0 until count) {
            assertEquals("short: samples interleaved verbatim", sl[i], q.read(16).toInt().toShort())
            assertEquals("short: samples interleaved verbatim", sr[i], q.read(16).toInt().toShort())
        }
        assertEquals("short: ID_END follows", 7L, q.read(3))
    }

    @Test
    fun singleSampleFrame() {
        val one = AlacEncoder.encodeFrame(shortArrayOf(4242), shortArrayOf(-4242), 1)
        val o = BitReader(one)
        o.read(3); o.read(4); o.read(12)
        assertEquals("count=1: flag is 1", 1L, o.read(1))
        o.read(2); o.read(1)
        assertEquals("count=1: count field is 1", 1L, o.read(32))
        assertEquals("count=1: L sample", 4242.toShort(), o.read(16).toInt().toShort())
        assertEquals("count=1: R sample", (-4242).toShort(), o.read(16).toInt().toShort())
        assertEquals("count=1: ID_END follows", 7L, o.read(3))
    }
}
