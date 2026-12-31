package com.opus.airvia.raop

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for the Kodi/libshairplay RAOP corrections (Airvia
 * 1.2.4 fix round 2, issue #2): SETUP control_port parsing, the sync
 * packet's type byte / first-packet form, and the retransmit reply's
 * 0x56 wrapper.
 *
 * Background, from reading libshairplay's source: the receiver ignores
 * sync contents but learns the return address for its retransmit
 * requests from any control packet — so sync must go to the receiver's
 * CONTROL port from the socket that listens for retransmit requests,
 * with payload type 0x54 (0xD4 with marker), first packet in the 0x90
 * form; and a retransmit reply must be a 4-byte header (0x80, 0xD6,
 * original seq) + the original packet verbatim — a bare verbatim
 * resend is discarded.
 */
class RaopConnectionTest {

    private fun u32(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private fun u64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private val rtpTs = 0x01020304
    private val ntp = (0x83AA7E80L shl 32) or 0x12345678L

    @Test
    fun setupTransportStoresControlPort() {
        val conn = RaopConnection("192.168.123.100", 36666, "192.168.123.126", true)
        conn.parseTransport(
            "RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;" +
                "server_port=6000;control_port=6001;timing_port=6002",
        )
        assertEquals("transport: control_port parsed", 6001, conn.controlPort)

        val connNoCtl = RaopConnection("192.168.123.100", 36666, "192.168.123.126", true)
        connNoCtl.parseTransport("RTP/AVP/UDP;unicast;server_port=6000;timing_port=6002")
        assertEquals("transport: missing control_port -> 0", 0, connNoCtl.controlPort)
    }

    @Test
    fun firstSyncPacket() {
        val first = RaopConnection.buildSyncPacket(true, rtpTs, ntp)
        assertEquals("sync first: 20 bytes", 20, first.size)
        assertEquals("sync first: byte0 is 0x90 (special first form)", 0x90.toByte(), first[0])
        assertEquals("sync first: byte1 is 0xD4 (type 0x54 + marker)", 0xD4.toByte(), first[1])
        assertEquals("sync first: seq field is 7", 0.toByte(), first[2])
        assertEquals("sync first: seq field is 7", 7.toByte(), first[3])
        assertEquals("sync first: rtptime at offset 4", rtpTs.toLong(), u32(first, 4))
        assertEquals("sync first: NTP at offset 8", ntp, u64(first, 8))
        assertEquals("sync first: rtptime repeated at offset 16", rtpTs.toLong(), u32(first, 16))
    }

    @Test
    fun steadyStateSyncPacket() {
        val first = RaopConnection.buildSyncPacket(true, rtpTs, ntp)
        val next = RaopConnection.buildSyncPacket(false, rtpTs, ntp)
        assertEquals("sync next: byte0 is 0x80", 0x80.toByte(), next[0])
        assertEquals("sync next: byte1 is 0xD4 (not 0xD6)", 0xD4.toByte(), next[1])
        assertArrayEquals("sync next: payload identical to first apart from byte0", first.copyOfRange(1, 20), next.copyOfRange(1, 20))
    }

    @Test
    fun retransmitReplyWrapsOriginalPacket() {
        val orig = ByteArray(12 + 1412) { (it * 7 % 251).toByte() }
        orig[0] = 0x80.toByte()
        orig[1] = 0x60.toByte() // an audio packet: PT 96
        val resend = RaopConnection.buildResendPacket(0xBEEF, orig)
        assertEquals("resend: size = 4 + original", 4 + orig.size, resend.size)
        assertEquals("resend: byte0 is 0x80", 0x80.toByte(), resend[0])
        assertEquals("resend: byte1 is 0xD6 (type 0x56 + marker)", 0xD6.toByte(), resend[1])
        assertEquals("resend: header carries original seq", 0xBE.toByte(), resend[2])
        assertEquals("resend: header carries original seq", 0xEF.toByte(), resend[3])
        assertArrayEquals("resend: original packet verbatim after header", orig, resend.copyOfRange(4, resend.size))
        val resend0 = RaopConnection.buildResendPacket(0, orig)
        assertEquals("resend: seq 0 header", 0.toByte(), resend0[2])
        assertEquals("resend: seq 0 header", 0.toByte(), resend0[3])
    }

    @Test
    fun timingReplyEchoesSendTime() {
        // A receiver's 0xD2 request carries its sendtime at offset 8 and
        // zeroes at offset 24. The reply must echo the sendtime as reftime
        // at 8, put receive at 16 and transmit at 24 (pyatv TimingPacket).
        // The old code had all three shifted one slot, so transmit read 0.
        fun putU64(b: ByteArray, off: Int, v: Long) {
            for (i in 0 until 8) b[off + i] = (v ushr ((7 - i) * 8)).toByte()
        }
        val treq = ByteArray(32)
        treq[0] = 0x80.toByte()
        treq[1] = 0xD2.toByte()
        treq[2] = 0.toByte()
        treq[3] = 7.toByte()
        putU64(treq, 8, 0x1122334455667788L) // request sendtime
        val rx = 0x2233445566778899L
        val tx = 0x3344556677889900L
        val trep = RaopConnection.buildTimingReply(treq, rx, tx)
        assertEquals("timing reply: 32 bytes", 32, trep.size)
        assertEquals("timing reply: byte1 is 0xD3", 0xD3.toByte(), trep[1])
        assertEquals("timing reply: seq field is 7", 0.toByte(), trep[2])
        assertEquals("timing reply: seq field is 7", 7.toByte(), trep[3])
        assertEquals("timing reply: reftime echoes request sendtime", 0x1122334455667788L, u64(trep, 8))
        assertEquals("timing reply: recvtime at 16", rx, u64(trep, 16))
        assertEquals("timing reply: sendtime at 24 is transmit (not 0)", tx, u64(trep, 24))
        assertEquals("timing reply: constant is 0.25 s of lead", 11025, RaopConnection.RAOP_AUDIO_LEAD_FRAMES)
    }
}
