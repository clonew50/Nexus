package com.nexus.android.identity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps identity secrets with a hardware-backed Android Keystore key (AES-GCM).
 * Only the wrapped blob is persisted in ordinary app storage; the raw seed never
 * leaves process memory.
 */
class AndroidKeyVault(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasIdentity(): Boolean = prefs.contains(KEY_WRAPPED)

    /** Encrypts the secret blob for local storage. */
    fun wrap(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, secretKey())
        }
        val sealed = cipher.doFinal(data)
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + sealed
    }

    fun unwrap(data: ByteArray): ByteArray? = try {
        require(data.size > 17)
        val ivLength = data[0].toInt() and 0xFF
        val iv = data.copyOfRange(1, 1 + ivLength)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        }
        cipher.doFinal(data.copyOfRange(1 + ivLength, data.size))
    } catch (_: Exception) {
        null
    }

    fun storeWrapped(data: ByteArray) {
        prefs.edit().putString(KEY_WRAPPED, Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }

    fun loadWrapped(): ByteArray? =
        prefs.getString(KEY_WRAPPED, null)?.let { Base64.decode(it, Base64.NO_WRAP) }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun secretKey(): SecretKey {
        val keystore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keystore.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "nexus-identity-wrap-v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "nexus.identity.wrap"
        private const val KEY_WRAPPED = "wrappedB64"
    }
}