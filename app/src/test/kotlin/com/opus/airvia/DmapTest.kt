package com.opus.airvia

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** DMAP metadata tags. */
class DmapTest {

    @Test
    fun tagLayout() {
        val body = Dmap.metadataBody("Song", "Artist", "Album")
        val expected = "minm".toByteArray() + byteArrayOf(0, 0, 0, 4) +
            "Song".toByteArray() +
            "asar".toByteArray() + byteArrayOf(0, 0, 0, 6) +
            "Artist".toByteArray() +
            "asal".toByteArray() + byteArrayOf(0, 0, 0, 5) +
            "Album".toByteArray()
        assertArrayEquals("dmap exact layout", expected, body)
    }

    @Test
    fun emptyFieldsAreSkipped() {
        assertTrue("dmap all empty", Dmap.metadataBody("", "  ", "").isEmpty())
        val partial = Dmap.metadataBody("", "A", "")
        assertEquals("dmap skips empties", 9, partial.size)
        assertEquals("dmap skips empties", "asar", partial.copyOf(4).toString(Charsets.US_ASCII))
    }

    @Test
    fun longFieldsAreCapped() {
        val long = Dmap.metadataBody("x".repeat(500), "", "")
        assertEquals("dmap field cap 120", 8 + 120, long.size)
    }

    @Test
    fun lengthCountsUtf8Bytes() {
        val utf = Dmap.metadataBody("Café", "", "")
        // "Café" = 5 UTF-8 bytes; length byte must say 5.
        assertEquals("dmap utf8 length", 8 + 5, utf.size)
        assertEquals("dmap utf8 length", 5, utf[7].toInt())
    }
}
