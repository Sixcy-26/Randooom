package com.sixcy.randooom.peer

import android.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

object EncryptionHelper {
    private const val KEY_ALGORITHM = "AES"
    private const val CIPHER_TRANSFORMATION = "AES/ECB/PKCS5Padding"
    private const val DEFAULT_SECRET = "RandooomSecureP2P"

    private fun getKey(secret: String = DEFAULT_SECRET): SecretKeySpec {
        val padded = (secret + "0123456789abcdef").take(16).toByteArray(Charsets.UTF_8)
        return SecretKeySpec(padded, KEY_ALGORITHM)
    }

    fun encrypt(plainText: String, secret: String = DEFAULT_SECRET): String {
        return try {
            if (plainText.isBlank()) return plainText
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getKey(secret))
            val encryptedBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
        } catch (e: Exception) {
            e.printStackTrace()
            plainText
        }
    }

    fun decrypt(cipherText: String, secret: String = DEFAULT_SECRET): String {
        return try {
            if (cipherText.isBlank() || !cipherText.matches(Regex("^[A-Za-z0-9+/=]+$")) || cipherText.length < 4) {
                return cipherText
            }
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getKey(secret))
            val decodedBytes = Base64.decode(cipherText, Base64.NO_WRAP)
            val decryptedBytes = cipher.doFinal(decodedBytes)
            String(decryptedBytes, Charsets.UTF_8)
        } catch (e: Exception) {
            cipherText
        }
    }
}
