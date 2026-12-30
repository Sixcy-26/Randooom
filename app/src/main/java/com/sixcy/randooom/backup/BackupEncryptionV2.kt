package com.sixcy.randooom.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.util.Base64

import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Deprecated("Backup Drive lama dinonaktifkan.")
object BackupEncryptionV2 {
    const val FORMAT_V2 = "randooom-backup-v2"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_LEN = 256
    private const val IV_LEN = 12
    private const val SALT_LEN = 16
    private const val GCM_TAG_BITS = 128

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS_PREFIX = "randooom_secure_alias_"
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"

    /**
     * Encrypts app backup payload containing ncryptsec, profile, friends, groups, and chats using AES-256-GCM.
     */
    fun encryptBackup(
        passphrase: CharArray,
        ncryptsec: String,
        profileJson: String,
        friendsJson: String,
        groupsJson: String,
        chatsJson: String
    ): String {
        require(passphrase.size >= 8) {
            "Kata sandi minimal 8 karakter."
        }
        val salt = ByteArray(SALT_LEN).apply { SecureRandom().nextBytes(this) }
        val iv = ByteArray(IV_LEN).apply { SecureRandom().nextBytes(this) }

        val derivedKey = deriveKey(passphrase, salt)
        val dataObj = JSONObject().apply {
            put("format", FORMAT_V2)
            put("version", 2)
            put("ncryptsec", ncryptsec)
            put("profile", JSONObject(profileJson))
            put("friends", org.json.JSONArray(friendsJson))
            put("groups", org.json.JSONArray(groupsJson))
            put("chats", JSONObject(chatsJson))
            put("created_at", System.currentTimeMillis())
        }
        val plainBytes = dataObj.toString().toByteArray(Charsets.UTF_8)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, derivedKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = try {
            cipher.doFinal(plainBytes)
        } finally {
            plainBytes.fill(0)
            runCatching { derivedKey.encoded?.fill(0) }
        }

        val container = JSONObject().apply {
            put("format", FORMAT_V2)
            put("version", 2)
            put("salt", Base64.getEncoder().encodeToString(salt))
            put("iv", Base64.getEncoder().encodeToString(iv))
            put("ciphertext", Base64.getEncoder().encodeToString(ciphertext))
        }
        return container.toString()
    }

    /**
     * Decrypts randooom-backup-v2 backup container with fail-closed guarantee.
     */
    fun decryptBackup(passphrase: CharArray, rawPayload: String): JSONObject {
        require(passphrase.isNotEmpty()) { "Password tidak boleh kosong." }
        val container = JSONObject(rawPayload)
        val format = container.optString("format", "")
        require(format == FORMAT_V2) { "Format file cadangan tidak dikenali atau usang." }

        val saltB64 = container.getString("salt")
        val ivB64 = container.getString("iv")
        val ctB64 = container.getString("ciphertext")

        val salt = Base64.getDecoder().decode(saltB64)
        val iv = Base64.getDecoder().decode(ivB64)
        val ciphertext = Base64.getDecoder().decode(ctB64)

        val derivedKey = deriveKey(passphrase, salt)
        try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, derivedKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(ciphertext)
            return try {
                JSONObject(String(plainBytes, Charsets.UTF_8))
            } finally {
                plainBytes.fill(0)
            }
        } catch (e: Exception) {
            throw IllegalArgumentException("Password salah atau file cadangan rusak.", e)
        } finally {
            runCatching { derivedKey.encoded?.fill(0) }
        }
    }

    /**
     * Android Keystore secure storage for auto-backup passphrases and private keys.
     */
    fun saveSecureLocal(context: Context, pubkeyHex: String, keyName: String, plainText: String) {
        val alias = aliasFor(pubkeyHex, keyName)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias))
        val plainBytes = plainText.toByteArray(Charsets.UTF_8)
        val ct = cipher.doFinal(plainBytes)
        val ivB64 = Base64.getEncoder().encodeToString(cipher.iv)
        val ctB64 = Base64.getEncoder().encodeToString(ct)
        val combined = "$ivB64:$ctB64"
        val prefs = context.applicationContext.getSharedPreferences("randooom_secure_keystore_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString(alias, combined).apply()
        plainBytes.fill(0)
    }

    fun loadSecureLocal(context: Context, pubkeyHex: String, keyName: String): String? {
        val alias = aliasFor(pubkeyHex, keyName)
        val prefs = context.applicationContext.getSharedPreferences("randooom_secure_keystore_prefs", Context.MODE_PRIVATE)
        val combined = prefs.getString(alias, null) ?: return null
        val parts = combined.split(":")
        if (parts.size != 2) return null
        return try {
            val iv = Base64.getDecoder().decode(parts[0])
            val ct = Base64.getDecoder().decode(parts[1])
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(alias), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(ct)
            try {
                String(plainBytes, Charsets.UTF_8)
            } finally {
                plainBytes.fill(0)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun removeSecureLocal(context: Context, pubkeyHex: String, keyName: String) {
        val alias = aliasFor(pubkeyHex, keyName)
        val prefs = context.applicationContext.getSharedPreferences("randooom_secure_keystore_prefs", Context.MODE_PRIVATE)
        prefs.edit().remove(alias).apply()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }

    private fun aliasFor(pubkeyHex: String, keyName: String): String =
        KEYSTORE_ALIAS_PREFIX + pubkeyHex.trim().lowercase().take(16) + "_" + keyName.trim().lowercase()

    private fun getOrCreateKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_LEN)
        val bytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            SecretKeySpec(bytes.copyOf(), "AES")
        } finally {
            bytes.fill(0)
        }
    }
}


