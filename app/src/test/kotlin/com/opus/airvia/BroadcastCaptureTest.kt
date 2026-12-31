package com.opus.airvia

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fan-out of captured audio to several consumers. */
class BroadcastCaptureTest {

    @Test
    fun consumersReceiveIdenticalChunks() {
        val hub = BroadcastCapture()
        val c1 = hub.newConsumer()
        val c2 = hub.newConsumer()
        assertNull("broadcast empty read null", c1.nextInterleaved())
        val chunk = ShortArray(352 * 2) { (it % 30000).toShort() }
        hub.push(chunk)
        val a = c1.nextInterleaved()
        val b = c2.nextInterleaved()
        assertArrayEquals("broadcast fan-out identical", chunk, a)
        assertArrayEquals("broadcast fan-out identical", chunk, b)
        assertNull("broadcast drained", c1.nextInterleaved())
    }

    @Test
    fun lateJoinerStartsAtLiveEdge() {
        // Late joiner starts at the live edge, not at frame zero.
        val hub = BroadcastCapture()
        hub.push(ShortArray(352 * 4) { 7 })
        val late = hub.newConsumer()
        assertNull("broadcast late joiner waits", late.nextInterleaved())
        hub.push(ShortArray(352 * 2) { 9 })
        val got = late.nextInterleaved()
        assertNotNull("broadcast late joiner gets new data", got)
        assertTrue("broadcast late joiner gets new data", got!!.all { it == 9.toShort() })
    }

    @Test
    fun laggingConsumerSnapsForward() {
        // Lagging consumer snaps to the oldest retained frame.
        val hub = BroadcastCapture()
        val slow = hub.newConsumer()
        val totalFrames = 44100 * 8 + 5000 // capacity + overflow
        val ramp = ShortArray(totalFrames * 2) { i ->
            ((i / 2) % 30000).toShort()
        }
        hub.push(ramp)
        val got = slow.nextInterleaved()
        val firstFrame = (got?.get(0)?.toInt() ?: -1)
        val expectedFirst = (totalFrames - 44100 * 8) % 30000
        assertEquals("broadcast snap-forward (first $firstFrame want $expectedFirst)", expectedFirst, firstFrame)
    }

    @Test
    fun readFramesReturnsWhatIsThere() {
        // readFrames path (HTTP server): waits, returns what's there.
        val hub = BroadcastCapture()
        val c = hub.newConsumer()
        hub.push(ShortArray(100 * 2) { 5 })
        val got = c.readFrames(1000, 50)
        assertEquals("broadcast readFrames partial", 200, got.size)
        assertTrue("broadcast readFrames partial", got.all { it == 5.toShort() })
        hub.finish()
        assertTrue("broadcast consumer finished", c.finished)
    }
}
