package com.opus.airvia.ap2

import org.junit.Assert.assertEquals
import org.junit.Test

/** Binary plist reader, fed by the writer. */
class BplistReaderTest {

    @Test
    fun readerRoundTripsWriterOutput() {
        val written = BplistWriter.write(mapOf(
            "eventPort" to 7001,
            "streams" to listOf(mapOf("dataPort" to 6000, "controlPort" to 6001)),
            "name" to "Bedroom",
            "neg" to -70000,
            "nothing" to null,
        ))
        val root = BplistReader.read(written) as BplistReader.Val.Dict
        assertEquals("R1 eventPort", 7001L, root.int("eventPort"))
        val s0 = root.arr("streams")!!.list[0] as BplistReader.Val.Dict
        assertEquals("R2 stream ports", 6000L, s0.int("dataPort"))
        assertEquals("R2 stream ports", 6001L, s0.int("controlPort"))
        assertEquals("R3 neg + null", -70000L, root.int("neg"))
        assertEquals("R3 neg + null", BplistReader.Val.Null, root.map["nothing"])
        assertEquals("R4 string", "Bedroom", root.str("name"))
    }
}
