package com.opus.airvia.ap2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** TLV8 encoding. */
class Tlv8Test {

    private fun hx(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    @Test
    fun smallValuesRoundTrip() {
        val entries = listOf(0x00 to byteArrayOf(0x00), 0x06 to byteArrayOf(0x01), 0x10 to byteArrayOf(0x00))
        val enc = Tlv8.encode(entries)
        assertArrayEquals("T1 M1 body exact bytes", hx("000100060101100100"), enc)
        val dec = Tlv8.decode(enc)
        assertEquals("T2 round-trip small values", 3, dec.size)
        assertArrayEquals("T2 round-trip small values", byteArrayOf(0x01), dec[1].second)
        assertArrayEquals("T2 round-trip small values", byteArrayOf(0x00), Tlv8.first(dec, 0x10)!!)
    }

    @Test
    fun longValueIsFragmented() {
        val big = ByteArray(300) { it.toByte() }
        val enc = Tlv8.encode(listOf(0x03 to big))
        assertEquals("T3 >255B fragments to 255+45", 2 + 255 + 2 + 45, enc.size)
        assertEquals("T3 >255B fragments to 255+45", 255, (enc[1].toInt() and 0xFF))
        assertEquals("T3 >255B fragments to 255+45", 0x03, (enc[257].toInt() and 0xFF))
        assertEquals("T3 >255B fragments to 255+45", 45, (enc[258].toInt() and 0xFF))
        val dec = Tlv8.decode(enc)
        assertEquals("T4 fragments decode back to one 300B value", 1, dec.size)
        assertArrayEquals("T4 fragments decode back to one 300B value", big, dec[0].second)
    }

    @Test
    fun separatorAndErrorNames() {
        val enc = Tlv8.encode(listOf(0xFF to ByteArray(0)))
        assertArrayEquals("T5 zero-length separator", hx("ff00"), enc)
        assertEquals("T6 error names", "authentication", Tlv8.errorName(0x02))
        assertEquals("T6 error names", "busy", Tlv8.errorName(0x07))
        assertEquals("T6 error names", "code 66", Tlv8.errorName(0x42))
    }
}
