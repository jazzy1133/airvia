package com.opus.airvia.ap2

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** HKDF-SHA-512 against Python `cryptography` vectors. */
class HkdfTest {

    private fun hx(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    @Test
    fun vector0() {
        val okm = Hkdf.derive(hx("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"), hx("000102030405060708090a0b0c"), "".toByteArray(), 42)
        assertArrayEquals("H1 vector 0 (42B)", hx("f81b87481a18b664936daeb222f58cba0ebc55f5c85996b9f1cb396c327b70bb4c50fc5671cc1eca2f27"), okm)
    }

    @Test
    fun vector1() {
        val okm = Hkdf.derive(hx("00000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000"), hx("436f6e74726f6c2d53616c74"), "Control-Write-Encryption-Key".toByteArray(), 32)
        assertArrayEquals("H2 vector 1 (32B)", hx("2f6d8c137854b93c9391b8318745b59a90b8b9114c54532d561477859b7063fa"), okm)
    }

    @Test
    fun vector2() {
        val okm = Hkdf.derive(hx("ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"), hx("436f6e74726f6c2d53616c74"), "Control-Read-Encryption-Key".toByteArray(), 32)
        assertArrayEquals("H3 vector 2 (32B)", hx("f5a849cc2e6016a676db89527ef6109811fd423fca4473a2688c97e654139621"), okm)
    }
}
