package com.opus.airvia

import org.junit.Assert.assertEquals
import org.junit.Test

/** Unit tests for the cast notification's speaker line. */
class NotificationTextTest {

    @Test
    fun takeVolumeOfferedUnlessServiceIsRunning() {
        val offer = NotificationText::offerTakeVolume
        assertEquals("off", true, offer(false, false))
        assertEquals("listed as enabled but not bound", true, offer(true, false))
        assertEquals("switched off, not yet unbound", true, offer(false, true))
        assertEquals("running", false, offer(true, true))
    }

    @Test
    fun speakerLine() {
        assertEquals("no sessions", "", NotificationText.speakers(emptyList()))
        assertEquals(
            "one streaming speaker", "Kitchen",
            NotificationText.speakers(listOf("Kitchen" to true)),
        )
        assertEquals(
            "lists every speaker and marks the connecting one",
            "Living Room, Kitchen (connecting…)",
            NotificationText.speakers(listOf("Living Room" to true, "Kitchen" to false)),
        )
        assertEquals(
            "lists more than three",
            "A, B, C, D",
            NotificationText.speakers(listOf("A", "B", "C", "D").map { it to true }),
        )
    }
}
