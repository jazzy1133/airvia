package com.opus.airvia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the per-speaker status resolver (user/dev mode UI). */
class SpeakerStatusTest {

    private val failed = SpeakerStatus(StatusKind.FAILED, "x")

    private fun resolve(
        live: LiveState,
        sticky: SpeakerStatus? = null,
        reconnecting: Boolean = false,
        pinPrompt: Boolean = false,
    ) = StatusResolver.resolve(live, sticky, reconnecting, pinPrompt)

    @Test
    fun resolveMergesLiveAndStickyState() {
        assertEquals("live streaming beats sticky failure", StatusKind.CONNECTED, resolve(LiveState.STREAMING, failed).kind)
        assertEquals("connecting", StatusKind.CONNECTING, resolve(LiveState.CONNECTING).kind)
        assertEquals("reconnecting", StatusKind.RECONNECTING, resolve(LiveState.NONE, reconnecting = true).kind)
        assertEquals("sticky failure kept with detail", failed, resolve(LiveState.NONE, failed))
        assertEquals("pin prompt wins", StatusKind.NEEDS_PIN, resolve(LiveState.CONNECTING, pinPrompt = true).kind)
        assertEquals("idle", StatusKind.IDLE, resolve(LiveState.NONE).kind)
        assertEquals(
            "consent sticky survives",
            StatusKind.CONSENT_DENIED,
            resolve(LiveState.NONE, SpeakerStatus(StatusKind.CONSENT_DENIED)).kind,
        )
    }

    @Test
    fun classifyError() {
        fun assertKind(name: String, expected: StatusKind, message: String?) =
            assertEquals(name, expected, StatusResolver.classifyError(message))

        assertKind("PinRequired text", StatusKind.NEEDS_PIN, "receiver requires PIN pairing (HTTP 470)")
        assertKind("WrongPin text", StatusKind.NEEDS_PIN, "the receiver rejected that code — check it and try again")
        assertKind("refused", StatusKind.FAILED, "connection refused")
        assertKind("null", StatusKind.FAILED, null)
        assertKind("'mapping' is not a PIN", StatusKind.FAILED, "mapping failed while stopping")
        assertKind("PIN unavailable is a plain failure", StatusKind.FAILED, "PIN pairing is unavailable (no identity provider)")
    }

    @Test
    fun audibilityHold() {
        assertTrue("audible just now", Audibility.isAudible(10_000L, 10_000L))
        assertTrue("audible within hold", Audibility.isAudible(12_900L, 10_000L))
        assertFalse("silent after hold", Audibility.isAudible(13_001L, 10_000L))
    }

    @Test
    fun userLabels() {
        assertEquals("Permission needed", StatusResolver.userLabel(StatusKind.CONSENT_DENIED))
        assertEquals("Couldn't connect", StatusResolver.userLabel(StatusKind.FAILED))
        assertEquals("", StatusResolver.userLabel(StatusKind.IDLE))
    }
}
