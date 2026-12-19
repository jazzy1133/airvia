package com.opus.airvia.ap2

/**
 * Sender identity headers real Apple senders put on every RTSP request
 * (1.3.11, issue #11). Airvia sent none of these; Sonos's stack is
 * stricter than HomePod's and 403s handshakes that lack them. Pure —
 * unit-tested without sockets in tests/test_1311.kt.
 */
object AppleSenderHeaders {
    /**
     * The device ID this sender advertises — the same value as the
     * AP2 session SETUP plist `deviceID`, so the sender presents one
     * identity on every path.
     */
    const val DEVICE_ID = "5C:96:9D:88:11:22"

    /** AirPlay protocol version advertised by current senders (pyatv PR #2846). */
    const val PROTOCOL_VERSION = "1"

    /**
     * The X-Apple-* headers for one RTSP request. [sessionId] is the
     * per-session id (AP2 session UUID, RAOP session int); null omits
     * it — the pairing OPTIONS runs before any session exists.
     */
    fun headers(sessionId: String?): Map<String, String> {
        val m = linkedMapOf(
            "X-Apple-Device-ID" to DEVICE_ID,
            "X-Apple-ProtocolVersion" to PROTOCOL_VERSION,
        )
        if (sessionId != null) m["X-Apple-Session-ID"] = sessionId
        return m
    }
}
