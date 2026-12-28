package com.opus.airvia.ap2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ChaCha20-Poly1305 against RFC 8439 and Python `cryptography` vectors. */
class ChaCha20Poly1305Test {

    private fun hx(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    @Test
    fun rfc8439Vector() {
        val sealed = ChaCha20Poly1305.seal(hx("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f"), hx("070000004041424344454647"), hx("4c616469657320616e642047656e746c656d656e206f662074686520636c617373206f66202739393a204966204920636f756c64206f6666657220796f75206f6e6c79206f6e652074697020666f7220746865206675747572652c2073756e73637265656e20776f756c642062652069742e"), hx("50515253c0c1c2c3c4c5c6c7"))
        assertArrayEquals("C1 seal RFC 8439 A.5 #1", hx("d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc3ff4def08e4b7a9de576d26586cec64b61161ae10b594f09e26a7e902ecbd0600691"), sealed)
        val open = ChaCha20Poly1305.open(hx("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f"), hx("070000004041424344454647"), hx("d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc3ff4def08e4b7a9de576d26586cec64b61161ae10b594f09e26a7e902ecbd0600691"), hx("50515253c0c1c2c3c4c5c6c7"))
        assertArrayEquals("C1b open RFC 8439 A.5 #1", hx("4c616469657320616e642047656e746c656d656e206f662074686520636c617373206f66202739393a204966204920636f756c64206f6666657220796f75206f6e6c79206f6e652074697020666f7220746865206675747572652c2073756e73637265656e20776f756c642062652069742e"), open)
    }

    @Test
    fun emptyPlaintext() {
        val sealed = ChaCha20Poly1305.seal(hx("390c8c7d7247342cd8100f2f6f770d65d670e58e0351d8ae8e4f6eac342fc231"), hx("b7b08716eb3fc12896b96223"), hx(""), hx("74"))
        assertArrayEquals("C2 seal random 0B pt", hx("38f764cfbe019944e7ee0eda2734df4b"), sealed)
        val open = ChaCha20Poly1305.open(hx("390c8c7d7247342cd8100f2f6f770d65d670e58e0351d8ae8e4f6eac342fc231"), hx("b7b08716eb3fc12896b96223"), hx("38f764cfbe019944e7ee0eda2734df4b"), hx("74"))
        assertArrayEquals("C2b open random 0B pt", hx(""), open)
    }

    @Test
    fun oneByte() {
        val sealed = ChaCha20Poly1305.seal(hx("94287733c28ee8ba53bdb56b8824577d53ecc28a70a61c7510a1cd89216ca16c"), hx("ffcaea4987477e86dbccb970"), hx("46"), hx("fc2e18384e51d820c5c3ef80053a88ae"))
        assertArrayEquals("C3 seal random 1B pt", hx("1937ec32e91e674689f266f6f1b9b13b1f"), sealed)
        val open = ChaCha20Poly1305.open(hx("94287733c28ee8ba53bdb56b8824577d53ecc28a70a61c7510a1cd89216ca16c"), hx("ffcaea4987477e86dbccb970"), hx("1937ec32e91e674689f266f6f1b9b13b1f"), hx("fc2e18384e51d820c5c3ef80053a88ae"))
        assertArrayEquals("C3b open random 1B pt", hx("46"), open)
    }

    @Test
    fun fiveBytes() {
        val sealed = ChaCha20Poly1305.seal(hx("3996de50e801865b3698654ebf5200a5fa0939b99d7a1d7b282bf8234041f354"), hx("87d86c669fccbfe0e73d7e73"), hx("20ad0a7570"), hx(""))
        assertArrayEquals("C4 seal random 5B pt", hx("6c3a888d5b69fd5a3808d3402e24e2289dbf10ae93"), sealed)
        val open = ChaCha20Poly1305.open(hx("3996de50e801865b3698654ebf5200a5fa0939b99d7a1d7b282bf8234041f354"), hx("87d86c669fccbfe0e73d7e73"), hx("6c3a888d5b69fd5a3808d3402e24e2289dbf10ae93"), hx(""))
        assertArrayEquals("C4b open random 5B pt", hx("20ad0a7570"), open)
    }

    @Test
    fun sixteenBytes() {
        val sealed = ChaCha20Poly1305.seal(hx("241e752210a924798ef86d43f27cf2d0613031dcb5d8d2ef1b321fcead377f62"), hx("61e547d85d8eec7f26e23219"), hx("072f7955d0f8f66dcd1e54c201c787e8"), hx("d8f94f61976f1d1fa0"))
        assertArrayEquals("C5 seal random 16B pt", hx("a4452c74aeb109cd85813b7b04b3a71016f47f93ffb30cdf399c62e0f835b10c"), sealed)
        val open = ChaCha20Poly1305.open(hx("241e752210a924798ef86d43f27cf2d0613031dcb5d8d2ef1b321fcead377f62"), hx("61e547d85d8eec7f26e23219"), hx("a4452c74aeb109cd85813b7b04b3a71016f47f93ffb30cdf399c62e0f835b10c"), hx("d8f94f61976f1d1fa0"))
        assertArrayEquals("C5b open random 16B pt", hx("072f7955d0f8f66dcd1e54c201c787e8"), open)
    }

    @Test
    fun seventeenBytes() {
        val sealed = ChaCha20Poly1305.seal(hx("1d19f4501d295f232278ce3d7e1429d6a18568a07a87ca4399eaa12504ea3325"), hx("6d8743b2237dbd9150e09a04"), hx("993544873b364f8b906baf6887fa801a2f"), hx("8d1601aa428652e2da0439264c"))
        assertArrayEquals("C6 seal random 17B pt", hx("753c7b207665423f1ba22c2a579acd8a0dff9ac40d0f66a158f9267853bc090ed4"), sealed)
        val open = ChaCha20Poly1305.open(hx("1d19f4501d295f232278ce3d7e1429d6a18568a07a87ca4399eaa12504ea3325"), hx("6d8743b2237dbd9150e09a04"), hx("753c7b207665423f1ba22c2a579acd8a0dff9ac40d0f66a158f9267853bc090ed4"), hx("8d1601aa428652e2da0439264c"))
        assertArrayEquals("C6b open random 17B pt", hx("993544873b364f8b906baf6887fa801a2f"), open)
    }

    @Test
    fun sixtyFourBytes() {
        val sealed = ChaCha20Poly1305.seal(hx("12bd4bdc41159dba14b76b7f34b5d04f79535ad30c5baad27f885137c313f071"), hx("66ebb39c74720c62cca88e23"), hx("8eb3cca90e3b855b871337deb0a0df3bc5618216df0064badc23a9a03f999ed1a7ce974162d7c2599acf009b926bdca4eee2e26df2562b91ab2f789e73654b0c"), hx("7d"))
        assertArrayEquals("C7 seal random 64B pt", hx("bc662881f3b9b90a9ea15e0a7a9f402d9617a7760925e57069a1bc940819f205cf76493116d6df62ae7a8fb19e81176477094b691c9119332bf46621f89d951f6e6248523419cab56567f28dfeaef511"), sealed)
        val open = ChaCha20Poly1305.open(hx("12bd4bdc41159dba14b76b7f34b5d04f79535ad30c5baad27f885137c313f071"), hx("66ebb39c74720c62cca88e23"), hx("bc662881f3b9b90a9ea15e0a7a9f402d9617a7760925e57069a1bc940819f205cf76493116d6df62ae7a8fb19e81176477094b691c9119332bf46621f89d951f6e6248523419cab56567f28dfeaef511"), hx("7d"))
        assertArrayEquals("C7b open random 64B pt", hx("8eb3cca90e3b855b871337deb0a0df3bc5618216df0064badc23a9a03f999ed1a7ce974162d7c2599acf009b926bdca4eee2e26df2562b91ab2f789e73654b0c"), open)
    }

    @Test
    fun hundredBytes() {
        val sealed = ChaCha20Poly1305.seal(hx("f325e9d463c4fdcc7c4b0236d9705aed197f3ee944eda2e2dae451f3e6847e8d"), hx("f87a8ce12792788baba32946"), hx("4d76c44e6d20d4d0a9eed41f69d7c70ac2f403b498c7d670f9708bdff80ec7accf54ef410dc90d2adb45ec5d1985c2a76ce8a7acc28ed78129f0091ab37223140f7e660a4e7a40f23a6fee83bc553a539f370d9fc0cb65267c349a3d15b1dbbd23ae06d7"), hx("36ddb9eb4ede5a8af7eedf89a57d2c"))
        assertArrayEquals("C8 seal random 100B pt", hx("10486ab833ef4114255cfde1eeac51e615806a2a9df90c0975efb8de2a3a7332cc1ced5b217b101589ae7f79efd3d8dc936bd44f202652dbe831198fe52e60c30df9020d72794336d7a3559d5048150db7755a7dd63b3b85a71d9a2a03cef8d3373d093429f7e1a51b182cec7e3a645d6f7afeb1"), sealed)
        val open = ChaCha20Poly1305.open(hx("f325e9d463c4fdcc7c4b0236d9705aed197f3ee944eda2e2dae451f3e6847e8d"), hx("f87a8ce12792788baba32946"), hx("10486ab833ef4114255cfde1eeac51e615806a2a9df90c0975efb8de2a3a7332cc1ced5b217b101589ae7f79efd3d8dc936bd44f202652dbe831198fe52e60c30df9020d72794336d7a3559d5048150db7755a7dd63b3b85a71d9a2a03cef8d3373d093429f7e1a51b182cec7e3a645d6f7afeb1"), hx("36ddb9eb4ede5a8af7eedf89a57d2c"))
        assertArrayEquals("C8b open random 100B pt", hx("4d76c44e6d20d4d0a9eed41f69d7c70ac2f403b498c7d670f9708bdff80ec7accf54ef410dc90d2adb45ec5d1985c2a76ce8a7acc28ed78129f0091ab37223140f7e660a4e7a40f23a6fee83bc553a539f370d9fc0cb65267c349a3d15b1dbbd23ae06d7"), open)
    }

    @Test
    fun twoHundredBytes() {
        val sealed = ChaCha20Poly1305.seal(hx("8ee67cedc2ac0efda65df96cb584ae8f8d05612b7bd0fa7bf3fbe5082f9671cf"), hx("7c9cbcf2b0d9a9b4e88a9c80"), hx("763d62a13d5e626ef78d9033639774b85b9a07408c171b9540fb340691f0f5e1ae5e1a81f43a21cdfb251b4d4c9b2b7f3cd573c2e6e298db9c1e326a6c8729507a58265001d1e6f09510769390e824778765d93a734c8848241e549d93e03fef9bce8bfce02914dda5800d2e750a891459f0e28e5cdffb2ef0b2d1aaa43552a8d2fd93cd12e82da181a53bce00ecd31b60b9ffe21a68884393e0f83e0e7a519f07d02f733aec3c4eff958bd4f7f17ce94ac46145238dd4ae88019098fa4ce4f7b0aac1e9a4607ac4"), hx("d216a2f2c3c54d"))
        assertArrayEquals("C9 seal random 200B pt", hx("fa15ea69e5a1be13a47afe5cecf96139596eb29811ab6060cee1b92f07ab4e50c5f854e626674511a7e0f629f48044b6f13e737bfc68ee231e797185a7e5263c525047fcb284279e9ec991afda3ba2187ac7ea1b62f9b6eb1f34c5dd7acda655e8d4d9bb7b07b93ab1855fb22ac15ab676767f55b6ffd6481da44098ed84d88f0a46ef26c41d5b4f589536274a65dfee8d7f496d3b7b70420a15c8a9451f48f3f17c66f66923ef018dfe857981d4a3a1a666adeb7c1b88331c055f07f42059e39f668fc982b3e8caa9bec86acf3cad69b0a45741a3bf4ebd"), sealed)
        val open = ChaCha20Poly1305.open(hx("8ee67cedc2ac0efda65df96cb584ae8f8d05612b7bd0fa7bf3fbe5082f9671cf"), hx("7c9cbcf2b0d9a9b4e88a9c80"), hx("fa15ea69e5a1be13a47afe5cecf96139596eb29811ab6060cee1b92f07ab4e50c5f854e626674511a7e0f629f48044b6f13e737bfc68ee231e797185a7e5263c525047fcb284279e9ec991afda3ba2187ac7ea1b62f9b6eb1f34c5dd7acda655e8d4d9bb7b07b93ab1855fb22ac15ab676767f55b6ffd6481da44098ed84d88f0a46ef26c41d5b4f589536274a65dfee8d7f496d3b7b70420a15c8a9451f48f3f17c66f66923ef018dfe857981d4a3a1a666adeb7c1b88331c055f07f42059e39f668fc982b3e8caa9bec86acf3cad69b0a45741a3bf4ebd"), hx("d216a2f2c3c54d"))
        assertArrayEquals("C9b open random 200B pt", hx("763d62a13d5e626ef78d9033639774b85b9a07408c171b9540fb340691f0f5e1ae5e1a81f43a21cdfb251b4d4c9b2b7f3cd573c2e6e298db9c1e326a6c8729507a58265001d1e6f09510769390e824778765d93a734c8848241e549d93e03fef9bce8bfce02914dda5800d2e750a891459f0e28e5cdffb2ef0b2d1aaa43552a8d2fd93cd12e82da181a53bce00ecd31b60b9ffe21a68884393e0f83e0e7a519f07d02f733aec3c4eff958bd4f7f17ce94ac46145238dd4ae88019098fa4ce4f7b0aac1e9a4607ac4"), open)
    }

    @Test
    fun tamperedTagAndEmptyRoundTrip() {
        val bad = hx("d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc3ff4def08e4b7a9de576d26586cec64b61161ae10b594f09e26a7e902ecbd0600691")
        bad[10] = (bad[10].toInt() xor 0x01).toByte()
        assertNull("C9 tampered tag rejected", ChaCha20Poly1305.open(hx("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f"), hx("070000004041424344454647"), bad, hx("50515253c0c1c2c3c4c5c6c7")))
        val c10k = hx("390c8c7d7247342cd8100f2f6f770d65d670e58e0351d8ae8e4f6eac342fc231")
        val c10n = hx("b7b08716eb3fc12896b96223")
        val c10rt = ChaCha20Poly1305.open(c10k, c10n, ChaCha20Poly1305.seal(c10k, c10n, ByteArray(0)))
        assertNotNull("C10 empty plaintext round-trips", c10rt)
        assertTrue("C10 empty plaintext round-trips", c10rt!!.isEmpty())
    }
}
