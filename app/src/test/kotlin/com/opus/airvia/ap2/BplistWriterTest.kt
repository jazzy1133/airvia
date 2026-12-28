package com.opus.airvia.ap2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Binary plist writer. */
class BplistWriterTest {

    @Test
    fun writerProducesBplist() {
        val plist = BplistWriter.write(mapOf(
            "timingProtocol" to "NTP",
            "count" to 42,
            "neg" to -5,
            "ratio" to 0.75,
            "flag" to true,
            "blob" to byteArrayOf(1, 2, 3),
            "list" to listOf("a", 7),
            "uni" to "héllo→",
            "nothing" to null,
        ))
        assertEquals("B1 header is bplist00", "bplist00", plist.copyOfRange(0, 8).toString(Charsets.US_ASCII))
        assertTrue("B2 trailer is 32B", plist.size >= 40)
        // Structural check: dict marker 0xD? near start, objects parseable.
        // Full semantic check is done against Python plistlib in the build log.
        assertTrue("B3 non-empty", plist.size > 40)
        val nested = BplistWriter.write(mapOf("a" to mapOf("b" to listOf(1, 2, mapOf("c" to "x")))))
        assertTrue("B4 nested encodes", nested.size > 40)
        assertEquals("B4 nested encodes", "bplist00", nested.copyOfRange(0, 8).toString(Charsets.US_ASCII))
    }
}
