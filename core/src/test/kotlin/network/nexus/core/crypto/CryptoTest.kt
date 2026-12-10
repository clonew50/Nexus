package network.nexus.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class CryptoTest {

    @Test
    fun `ed25519 sign and verify roundtrip`() {
        val keys = NexusCrypto.ed25519Generate()
        val message = "hello nexus".toByteArray()
        val signature = NexusCrypto.ed25519Sign(keys.seed, message)
        assertEquals(64, signature.size)
        assertTrue(NexusCrypto.ed25519Verify(keys.publicKey, message, signature))

        val tampered = message.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assertFalse(NexusCrypto.ed25519Verify(keys.publicKey, tampered, signature))
    }

    @Test
    fun `ed25519 signature is deterministic`() {
        val keys = NexusCrypto.ed25519Generate()
        val message = ByteArray(48) { it.toByte() }
        val sig1 = NexusCrypto.ed25519Sign(keys.seed, message)
        val sig2 = NexusCrypto.ed25519Sign(keys.seed, message)
        assertArrayEquals(sig1, sig2)
    }

    @Test
    fun `x25519 agreement matches on both sides`() {
        val alice = NexusCrypto.x25519Generate()
        val bob = NexusCrypto.x25519Generate()
        val s1 = NexusCrypto.x25519Agree(alice.privateKey, bob.publicKey)
        val s2 = NexusCrypto.x25519Agree(bob.privateKey, alice.publicKey)
        assertArrayEquals(s1, s2)
    }

    @Test
    fun `chacha20 poly1305 matches jca implementation`() {
        val key = ByteArray(32) { (it + 0x80).toByte() }
        val nonce = ByteArray(12) { it.toByte() }
        val aad = network.nexus.core.util.ByteUtils.fromHex("50515253c0c1c2c3c4c5c6c7")
        val plaintext = "Ladies and Gentlemen of the class of '99: If I could offer you one tip for the future, sunscreen would be it.".toByteArray()

        val jca = Cipher.getInstance("ChaCha20-Poly1305")
        jca.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20-Poly1305"), javax.crypto.spec.IvParameterSpec(nonce))
        jca.updateAAD(aad)
        val expected = jca.doFinal(plaintext)

        val actual = NexusCrypto.chachaSeal(key, nonce, aad, plaintext)
        assertArrayEquals(expected, actual)
        assertArrayEquals(plaintext, NexusCrypto.chachaOpen(key, nonce, aad, actual))
    }

    @Test
    fun `chacha20 poly1305 rejects tampered ciphertext`() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(12) { (it * 2).toByte() }
        val sealed = NexusCrypto.chachaSeal(key, nonce, ByteArray(0), "secret".toByteArray())
        val tampered = sealed.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assertEquals(null, NexusCrypto.chachaOpen(key, nonce, ByteArray(0), tampered))
        assertEquals(null, NexusCrypto.chachaOpen(key, nonce, ByteArray(0), sealed.copyOfRange(1, sealed.size)))
    }

    @Test
    fun `hkdf sha256 matches rfc5869 test case 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = (0..12).map { it.toByte() }.toByteArray()
        val info = (0xf0..0xf9).map { it.toByte() }.toByteArray()
        val expectedHex =
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865"
        val okm = NexusCrypto.hkdfSha256(ikm, salt, info, 42)
        assertEquals(expectedHex, okm.joinToString("") { "%02x".format(it.toInt() and 0xFF) })
    }

    @Test
    fun `pbkdf2 matches jca implementation`() {
        val password = "correct horse battery staple".toCharArray()
        val salt = ByteArray(16) { (it * 7).toByte() }
        val iterations = 10_000
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password, salt, iterations, 256))
            .encoded
        val actual = NexusCrypto.pbkdf2Sha256(String(password).toByteArray(), salt, iterations)
        assertArrayEquals(expected, actual)
    }

    @Test
    fun `constant time equals`() {
        assertTrue(NexusCrypto.constantTimeEquals(byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 3)))
        assertFalse(NexusCrypto.constantTimeEquals(byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 4)))
        assertFalse(NexusCrypto.constantTimeEquals(byteArrayOf(1, 2, 3), byteArrayOf(1, 2)))
    }
}