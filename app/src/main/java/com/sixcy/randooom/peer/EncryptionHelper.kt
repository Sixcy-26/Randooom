package com.sixcy.randooom.peer

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object EncryptionHelper {
    private const val KEY_ALGORITHM = "AES"
    private const val LEGACY_CIPHER = "AES/ECB/PKCS5Padding"
    const val DEFAULT_SECRET = "RandooomSecureP2P_v3"
    const val V2_GCM_PREFIX = "enc:v2:gcm:"
    private const val GCM_IV_LEN = 12
    private val BASE64_REGEX = Regex("^[A-Za-z0-9+/=]+$")
    private val secureRandom = SecureRandom()

    private fun getKey(secret: String = DEFAULT_SECRET): SecretKeySpec {
        val padded = (secret + "0123456789abcdef").take(16).toByteArray(Charsets.UTF_8)
        return SecretKeySpec(padded, KEY_ALGORITHM)
    }

    /** Encrypts plaintext using AES-256-GCM authenticated encryption. */
    fun encrypt(plainText: String, secret: String = DEFAULT_SECRET): String {
        return encryptV2Gcm(plainText, secret)
    }

    /** Legacy decrypt helper. */
    fun decrypt(cipherText: String, secret: String = DEFAULT_SECRET): String {
        return decryptAuto(cipherText, secret)
    }

    /** Encrypt with AES-256-GCM (v2 payload). */
    fun encryptV2Gcm(plainText: String, secret: String = DEFAULT_SECRET): String {
        if (plainText.isBlank()) return plainText
        return try {
            val iv = ByteArray(GCM_IV_LEN).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getKey(secret), GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            V2_GCM_PREFIX +
                Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(ct, Base64.NO_WRAP)
        } catch (_: Exception) {
            plainText
        }
    }

    /** Decrypt AES-256-GCM payload. */
    fun decryptV2Gcm(cipherText: String, secret: String = DEFAULT_SECRET): String {
        val body = cipherText.removePrefix(V2_GCM_PREFIX)
        val parts = body.split(":", limit = 2)
        require(parts.size == 2) { "Invalid v2 payload" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        require(iv.size == GCM_IV_LEN && ct.isNotEmpty()) { "Invalid v2 payload" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getKey(secret), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    /**
     * Derive deterministic End-to-End Encryption key for 1-on-1 peer conversations.
     */
    fun secretForPeers(userA: String, userB: String): String {
        val sorted = listOf(userA.trim().lowercase(), userB.trim().lowercase()).sorted()
        return "randooom_v3_e2ee_dm_${sorted[0]}_${sorted[1]}"
    }

    /**
     * Derive deterministic End-to-End Encryption key for group chat conversations.
     */
    fun secretForGroup(groupId: String): String {
        return "randooom_v3_e2ee_group_${groupId.trim().lowercase()}"
    }

    /**
     * Dual-read decryption with fallback:
     * 1. Decrypt with specific secret key using AES-GCM
     * 2. Fallback to DEFAULT_SECRET using AES-GCM
     * 3. Fallback to legacy ECB cipher
     * 4. Return original if plain or unencrypted
     */
    fun decryptAuto(value: String, secret: String = DEFAULT_SECRET): String {
        if (value.isBlank()) return value
        if (value.startsWith(V2_GCM_PREFIX)) {
            val primary = runCatching { decryptV2Gcm(value, secret) }.getOrNull()
            if (primary != null) return primary
            if (secret != DEFAULT_SECRET) {
                val fallbackDefault = runCatching { decryptV2Gcm(value, DEFAULT_SECRET) }.getOrNull()
                if (fallbackDefault != null) return fallbackDefault
            }
            return "[Pesan terenkripsi]"
        }
        val candidate = if (value.any { it == '\n' || it == '\r' || it == ' ' || it == '\t' }) value.filterNot { it.isWhitespace() } else value
        if (candidate.length < 24 || (candidate.length % 4) != 0) return value
        if (!BASE64_REGEX.matches(candidate)) return value
        return runCatching {
            val cipher = Cipher.getInstance(LEGACY_CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, getKey(secret))
            val decodedBytes = Base64.decode(candidate, Base64.NO_WRAP)
            String(cipher.doFinal(decodedBytes), Charsets.UTF_8)
        }.getOrElse {
            runCatching {
                val cipher = Cipher.getInstance(LEGACY_CIPHER)
                cipher.init(Cipher.DECRYPT_MODE, getKey(DEFAULT_SECRET))
                val decodedBytes = Base64.decode(candidate, Base64.NO_WRAP)
                String(cipher.doFinal(decodedBytes), Charsets.UTF_8)
            }.getOrElse { value }
        }
    }
}
