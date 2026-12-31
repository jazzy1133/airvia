package com.opus.airvia.ap2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uncompressed ALAC frames and the test tone. */
class AlacFrameTest {

    @Test
    fun uncompressedFrameAndToneChunks() {
        val f = AlacFrame.buildUncompressed(ShortArray(704))
        assertEquals("L1 frame is 1412B", 1412, f.size)
        assertEquals("L2 header bytes", 0x20.toByte(), f[0])
        assertEquals("L2 header bytes", 0x00.toByte(), f[1])
        assertEquals("L2 header bytes", 0x02.toByte(), f[2])
        assertEquals("L3 end marker + pad", 0xC0.toByte(), f.last())
        val chunks = ToneGenerator.sineChunks(440.0, 1.0)
        assertEquals("L4 1s = 125 chunks", 125, chunks.size)
        assertTrue("L4 1s = 125 chunks", chunks.all { it.size == 704 })
    }
}
