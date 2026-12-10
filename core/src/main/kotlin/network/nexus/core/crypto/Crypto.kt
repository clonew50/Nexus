package network.nexus.core.crypto

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

/** Signed Ed25519 key pair material. [seed] is the 32-byte private seed. */
class Ed25519KeyPair(val publicKey: ByteArray, val seed: ByteArray) {
    init {
        require(publicKey.size == 32) { "Ed25519 public key must be 32 bytes" }
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
    }
}

/** X25519 key pair material used for key agreement (identified, not signed). */
class X25519KeyPair(val publicKey: ByteArray, val privateKey: ByteArray) {
    init {
        require(publicKey.size == 32) { "X25519 public key must be 32 bytes" }
        require(privateKey.size == 32) { "X25519 private key must be 32 bytes" }
    }
}

class CryptoException(message: String) : Exception(message)

/**
 * All cryptographic primitives used by Nexus. Thin, well-typed wrappers over
 * BouncyCastle lightweight API (works on JVM and Android; no custom crypto).
 */
object NexusCrypto {

    private val secureRandom: SecureRandom = SecureRandom()

    const val KEY_SIZE = 32
    const val NONCE_SIZE = 12
    const val TAG_BITS = 128

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(secureRandom::nextBytes)

    // ---------- hashing / kdf ----------

    fun sha256(data: ByteArray): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest(data)
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest()).apply { init(KeyParameter(key)) }
        mac.update(data, 0, data.size)
        val out = ByteArray(mac.macSize)
        mac.doFinal(out, 0)
        return out
    }

    /** RFC 5869 HKDF-SHA256. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length > 0)
        val realSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(realSalt, ikm)
        require(length <= 255 * KEY_SIZE) { "HKDF length too large" }
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var block = 1
        while (offset < length) {
            val mac = HMac(SHA256Digest()).apply { init(KeyParameter(prk)) }
            mac.update(t, 0, t.size)
            mac.update(info, 0, info.size)
            mac.update(byteArrayOf(block.toByte()), 0, 1)
            t = ByteArray(mac.macSize).also { mac.doFinal(it, 0) }
            val take = minOf(KEY_SIZE, length - offset)
            System.arraycopy(t, 0, out, offset, take)
            offset += take
            block++
        }
        return out
    }

    /** PBKDF2-HMAC-SHA256 (password stretching for local backups). */
    fun pbkdf2Sha256(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        val generator = PKCS5S2ParametersGenerator(SHA256Digest())
        generator.init(password, salt, iterations)
        val keyParameter = generator.generateDerivedMacParameters(KEY_SIZE * 8) as KeyParameter
        return keyParameter.key
    }

    // ---------- Ed25519 ----------

    fun ed25519Generate(): Ed25519KeyPair {
        val generator = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(secureRandom)) }
        val pair = generator.generateKeyPair()
        val private = pair.private as Ed25519PrivateKeyParameters
        val public = pair.public as Ed25519PublicKeyParameters
        return Ed25519KeyPair(public.encoded, private.encoded)
    }

    fun ed25519Sign(seed: ByteArray, data: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(seed))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    fun ed25519PublicKey(seed: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(seed).generatePublicKey().encoded

    fun ed25519KeyPairFromSeed(seed: ByteArray): Ed25519KeyPair =
        Ed25519KeyPair(ed25519PublicKey(seed), seed)

    fun ed25519Verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean {
        if (signature.size != 64 || publicKey.size != 32) return false
        return try {
            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            signer.update(data, 0, data.size)
            signer.verifySignature(signature)
        } catch (_: Exception) {
            false
        }
    }

    // ---------- X25519 ----------

    fun x25519Generate(): X25519KeyPair {
        val generator = X25519KeyPairGenerator().apply { init(X25519KeyGenerationParameters(secureRandom)) }
        val pair = generator.generateKeyPair()
        val private = pair.private as X25519PrivateKeyParameters
        val public = pair.public as X25519PublicKeyParameters
        return X25519KeyPair(public.encoded, private.encoded)
    }

    /** ECDH shared secret (32 bytes). */
    fun x25519Agree(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(privateKey, 0))
        val out = ByteArray(KEY_SIZE)
        agreement.calculateAgreement(X25519PublicKeyParameters(peerPublicKey, 0), out, 0)
        return out
    }

    fun x25519PublicKey(privateKey: ByteArray): ByteArray =
        X25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded

    // ---------- ChaCha20-Poly1305 ----------

    /** ChaCha20-Poly1305 AEAD. Returns ciphertext||tag. */
    fun chachaSeal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == KEY_SIZE) { "key must be 32 bytes" }
        require(nonce.size == NONCE_SIZE) { "nonce must be 12 bytes" }
        val cipher = ChaCha20Poly1305().apply { init(true, AEADParameters(KeyParameter(key), TAG_BITS, nonce, aad)) }
        val out = ByteArray(plaintext.size + TAG_BITS / 8)
        val length = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        cipher.doFinal(out, length)
        return out
    }

    /** Returns plaintext or null when authentication fails. */
    fun chachaOpen(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (key.size != KEY_SIZE || nonce.size != NONCE_SIZE || sealed.size <= TAG_BITS / 8) return null
        return try {
            val cipher = ChaCha20Poly1305().apply { init(false, AEADParameters(KeyParameter(key), TAG_BITS, nonce, aad)) }
            val out = ByteArray(sealed.size - TAG_BITS / 8)
            val length = cipher.processBytes(sealed, 0, sealed.size, out, 0)
            cipher.doFinal(out, length)
            out
        } catch (_: InvalidCipherTextException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    // ---------- misc ----------

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }
}