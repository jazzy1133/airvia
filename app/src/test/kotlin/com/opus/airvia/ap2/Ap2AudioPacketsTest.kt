package com.opus.airvia.ap2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** RTP audio, sync and timing packets. */
class Ap2AudioPacketsTest {

    @Test
    fun rtpHeader() {
        val h = Ap2AudioPackets.rtpHeader(1, 66150L, 12345L, true)
        assertEquals("P1 RTP header", 12, h.size)
        assertEquals("P1 RTP header", 0x80.toByte(), h[0])
        assertEquals("P1 RTP header", 0xE0.toByte(), h[1])
        assertEquals("P1 RTP header", 0x00.toByte(), h[2])
        assertEquals("P1 RTP header", 0x01.toByte(), h[3])
    }

    @Test
    fun payloadEncryptionRoundTrips() {
        val key = ByteArray(32) { it.toByte() }
        val h = Ap2AudioPackets.rtpHeader(1, 66150L, 12345L, true)
        val payload = AlacFrame.buildUncompressed(ShortArray(704) { 100 })
        val enc = Ap2AudioPackets.encryptAudioPayload(key, 0L, h, payload)
        assertEquals("P2 wire size", payload.size + 24, enc.size)
        val nonce12 = ByteArray(12)
        val dec = ChaCha20Poly1305.open(key, nonce12, enc.copyOfRange(0, enc.size - 8), h.copyOfRange(4, 12))
        assertArrayEquals("P3 decrypt round-trip", payload, dec)
    }

    @Test
    fun syncAndTimingPackets() {
        val s = Ap2AudioPackets.syncPacket(true, 66150L, 66150L, 1UL)
        assertEquals("P4 sync packet", 20, s.size)
        assertEquals("P4 sync packet", 0x90.toByte(), s[0])
        assertEquals("P4 sync packet", 0xD4.toByte(), s[1])
        val req = ByteArray(32) { i -> i.toByte() }
        val tr = Ap2AudioPackets.timingResponse(req, 2UL)
        assertEquals("P5 timing response", 32, tr.size)
        assertEquals("P5 timing response", 0xD3.toByte(), tr[1])
        assertArrayEquals("P5 timing response", req.copyOfRange(24, 32), tr.copyOfRange(8, 16))
    }

    @Test
    fun ntpConversionRoundTrips() {
        val ntp = Ap2AudioPackets.ntpNow()
        val ts = Ap2AudioPackets.ntp2ts(ntp, 44100)
        val back = Ap2AudioPackets.ts2ntp(ts, 44100)
        val diff = if (ntp > back) ntp - back else back - ntp
        assertTrue("P6 ntp round-trip", diff < 200000UL)
    }

    @Test
    fun syncEpochMapping() {
        // 1.2.2 sync-epoch mapping + pacing math (ported with the
        // Outro 1.3.4 fix). The receiver locks its playout clock to
        // this mapping; it must be a pure function of the RTP
        // timestamp under ONE fixed epoch (pyatv/owntone parity).
        val epoch = (0x83AA7E80UL shl 32)
        val epochTs = 66150UL
        assertEquals("P7 syncNtp at epoch == epoch", epoch, Ap2AudioPackets.syncNtp(epoch, epochTs, epochTs))
        assertEquals("P8 syncNtp +44100 frames == epoch + 2^32", epoch + (1UL shl 32), Ap2AudioPackets.syncNtp(epoch, epochTs, epochTs + 44100UL))
        assertEquals(
            "P9 syncNtp +352 frames",
            epoch + ((352UL shl 32) / 44100UL),
            Ap2AudioPackets.syncNtp(epoch, epochTs, epochTs + 352UL),
        )
        val mono = (0..10).all { i ->
            Ap2AudioPackets.syncNtp(epoch, epochTs, epochTs + (i * 4410).toULong()) >=
                Ap2AudioPackets.syncNtp(epoch, epochTs, epochTs + ((i - 1).coerceAtLeast(0) * 4410).toULong())
        }
        assertTrue("P10 syncNtp monotonic in rtpTs", mono)
        val sp = Ap2AudioPackets.syncPacket(
            false, 66150L + 44100L, 66150L,
            Ap2AudioPackets.syncNtp(epoch, epochTs, epochTs + 44100UL))
        assertEquals("P11 sync packet carries epoch-derived NTP", 20, sp.size)
        assertEquals("P11 sync packet carries epoch-derived NTP", 0x83.toByte(), sp[8])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0xAA.toByte(), sp[9])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0x7E.toByte(), sp[10])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0x81.toByte(), sp[11])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0.toByte(), sp[12])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0.toByte(), sp[15])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0xAE.toByte(), sp[18])
        assertEquals("P11 sync packet carries epoch-derived NTP", 0xAA.toByte(), sp[19])
    }

    @Test
    fun framesDuePacing() {
        assertEquals("P12 framesDue(0) == 0", 0L, Ap2AudioPackets.framesDue(0L))
        assertEquals("P13 framesDue(1s) == 44100", 44100L, Ap2AudioPackets.framesDue(1_000_000_000L))
        assertEquals("P14 framesDue(negative) == 0", 0L, Ap2AudioPackets.framesDue(-5L))
        assertEquals("P15 framesDue(8ms) == 352 (one packet)", 352L, Ap2AudioPackets.framesDue(8_000_000L))
        assertEquals("P16 framesDue(60s) == 2646000", 2_646_000L, Ap2AudioPackets.framesDue(60_000_000_000L))
    }
}
