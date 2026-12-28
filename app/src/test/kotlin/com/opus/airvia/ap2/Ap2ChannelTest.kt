package com.opus.airvia.ap2

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Encrypted control-channel framing. */
class Ap2ChannelTest {

    private val wk = ByteArray(32) { it.toByte() }
    private val rk = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun framesRoundTripAndTamperingFails() {
        val wire = ByteArrayOutputStream()
        val sender = Ap2Channel(ByteArrayInputStream(ByteArray(0)), wire, wk, rk)
        val msgs = listOf("OPTIONS * RTSP/1.0\r\nCSeq: 0\r\n\r\n", "", "x".repeat(500))
        for (m in msgs) sender.sendFrame(m.toByteArray())
        val raw = wire.toByteArray()
        val receiver = Ap2Channel(ByteArrayInputStream(raw), ByteArrayOutputStream(), rk, wk)
        assertTrue("A1 3 frames round-trip", msgs.indices.all { i -> receiver.readFrame().contentEquals(msgs[i].toByteArray()) })
        val tampered = raw.copyOf()
        tampered[10] = (tampered[10].toInt() xor 0x01).toByte()
        val badRx = Ap2Channel(ByteArrayInputStream(tampered), ByteArrayOutputStream(), rk, wk)
        val tamperFails = try { badRx.readFrame(); false } catch (_: Exception) { true }
        assertTrue("A2 tampered frame fails", tamperFails)
    }

    @Test
    fun additionalDataIsBoundToTheTag() {
        // AAD binding: same key/nonce/plaintext, different AAD must not open.
        val aadOk = ChaCha20Poly1305.open(wk, ByteArray(12), ChaCha20Poly1305.seal(wk, ByteArray(12), "hi".toByteArray(), byteArrayOf(5, 0)), byteArrayOf(5, 0))
        val aadBad = ChaCha20Poly1305.open(wk, ByteArray(12), ChaCha20Poly1305.seal(wk, ByteArray(12), "hi".toByteArray(), byteArrayOf(5, 0)), byteArrayOf(6, 0))
        assertArrayEquals("A3 AAD is bound to the tag", "hi".toByteArray(), aadOk)
        assertNull("A3 AAD is bound to the tag", aadBad)
    }

    @Test
    fun largePayloadIsChunked() {
        // Chunking: 2500B -> 1024+1024+452 frames, reassembled by repeated reads.
        val wire2 = ByteArrayOutputStream()
        val big = ByteArray(2500) { it.toByte() }
        Ap2Channel(ByteArrayInputStream(ByteArray(0)), wire2, wk, rk).sendFrame(big)
        val rx2 = Ap2Channel(ByteArrayInputStream(wire2.toByteArray()), ByteArrayOutputStream(), rk, wk)
        val got = rx2.readFrame() + rx2.readFrame() + rx2.readFrame()
        assertArrayEquals("A4 2500B chunked into 3 frames", big, got)
    }
}
