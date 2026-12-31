package com.opus.airvia.ap2

import java.math.BigInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SRP-6a client against srptools 1.0.1 (pyatv's backend) formulas with fixed
 * a/salt/b. NOTE: srptools hashes integers in minimal-length big-endian inside
 * proofs (H(g) uses g as a single 0x05 byte, not 384-byte padded) — verified
 * 2026-09-27.
 */
class SrpClientTest {

    private fun hx(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    @Test
    fun proofsMatchReference() {
        assertEquals("S1 N is 3072-bit", 3072, SrpClient.N.bitLength())
        val salt = hx("00112233445566778899aabbccddeeff")
        val bBytes = hx("9d14fecbd1554d8089b48288853d13353e0fffeaf3453778b6aa22e2cbdf11f02209e30bd21186e426bbf01978b97108aaad6a1f803966cedb7fc5a3e529ad887ef5b70dfafb9f6d1786e3b88b4a7ca62513ccbb0b1150efa786a65a715a4cc2a9b2d10d5e9e40a8ba1cfdffe4c8f95d24e03065359bf0f3aed7a6379a31e2cc3dfb22f4b42ec9c90dc223aff181c824a2296f47e07aae2b82190b3eb8399b2741675134ca602197a286a74ec3983b737a8ca6d4611498722efff749fdd308174ccb1291e068a69f97348b035c4849a19d44fe20c5e1bcb688ba77b10415f1db925fe7b34bc9c4a1cd4fe5ebd9bdcda820dddcd08a693b50dd39c65fef62d29a80ba003dd9d9ffdb56c36fe83dc435558674fd2c8d27ae8b5ca788467dc66ba96e30ddd7c291b1e1ea518e549bc32cdea42b70c2930b9e3bcc98800fd0ba851b1f0a1afa31e0376d5038728f9d282df533b6f9c9940775b50024d42b5fe07677ee1bb5ff72f8e34dc95a00f52acf0341c062018d021105b41288d61458d6e6bf")
        val a = BigInteger("a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3a3", 16)
        val keys = SrpClient.compute(salt, bBytes, a)
        assertArrayEquals("S2 A == g^a mod N", hx("58ea94a5f25202e6498ad66a58cc77678f23c27b1b4224cb29a35c16f91dd3304447ac027b27693ac034f50b67e3a2eb88b3e7d7f412ce13c823bc765f42718244be1bf214eb52ae194943acde7e6902876b746966bd93646572839a5f64091a7d1474e56da56fa36815c40a3f487f69535b27d7c481dd36cec604bfa23cabe9e1c2c7038c0587404204e1ee60d2ce3439ba3e5277604c81f91d39061b781b27c4de0d6666543d128e57facf313fda71e30a63532cac1428cd2dfecd2ca48db2fddf3139ae5d6399f3a26974454e8e7cebe4eafaa997bc4d54d78e292fe66ad80fb7291aff3b60467fa05e225ce1f8f4b3c6abb12c04f4d83f12367df38dd94b7b6cddc5aeeae55aeaf16811198bb82702357485b1e2a0cc86c77791f8d9bb62cbfc2e4720eae25f73fb7623dab48cb0e576f5be5986ca94fb8045dc0b0fd07d2f1daca003bb0662ff0cc0426cf06296526a515bef11f2b6c9db5c7db04eb4057c8f9bcd24f2249bf4c813acbc0de338f2d96094c77d4665e2afc5d3455da926"), keys.aPub)
        assertArrayEquals("S3 K matches", hx("b51060013ad17a5729d065c4dea4be5c83ee56f9ac83ad490fc98c5c78043d933e09ab6ebc204a12f6c1c46fad67f30e7b77e906451ba0d82b60ce7194818751"), keys.k64)
        assertArrayEquals("S4 M1 proof matches", hx("48c63695529ea535778a47d1f0db97f5a63c0c2af40d786ee1675e60ace0dcb1b2a18deae003be435ce1c698a70f8b114cca2f9b3d086b811fa05e7968960e38"), keys.m1)
        assertTrue("S5 server M2 proof verifies", SrpClient.verifyServerProof(keys.aPub, keys.m1, keys.k64, hx("543e8a33addc47db4bc79b4f3c751ec6de0b20026930658ed582039f8699f3f92516f6292342e2027ac3ac6c4b74774785d2723a4566099bf1de1b3e95b68862")))
        val badProof = hx("543e8a33addc47db4bc79b4f3c751ec6de0b20026930658ed582039f8699f3f92516f6292342e2027ac3ac6c4b74774785d2723a4566099bf1de1b3e95b68862").also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertFalse("S6 tampered M2 proof rejected", SrpClient.verifyServerProof(keys.aPub, keys.m1, keys.k64, badProof))
        assertEquals("S7 pad() is 384B big-endian", 384, SrpClient.pad(BigInteger.valueOf(5)).size)
        assertEquals("S7 pad() is 384B big-endian", 5.toByte(), SrpClient.pad(BigInteger.valueOf(5))[383])
    }
}
