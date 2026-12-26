package com.sixcy.randooom.peer

import java.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object EncryptionHelper {
    private const val KEY_ALGORITHM = "AES"
    private const val GCM_TRANSFORM = "AES/GCM/NoPadding"
    private const val LEGACY_CIPHER = "AES/ECB/PKCS5Padding"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val KEY_LEN_32 = 32

    const val DEFAULT_SECRET = "RandooomSecureP2P_v3"
    const val V2_GCM_PREFIX = "enc:v2:gcm:"
    const val V3_GCM_PREFIX = "enc:v3:gcm:"
    const val DECRYPT_FAIL_PLACEHOLDER = "[Pesan terenkripsi tidak dapat didekripsi]"

    private val BASE64_REGEX = Regex("^[A-Za-z0-9+/=]+$")
    private val secureRandom = SecureRandom()

    /** Legacy 16-byte key derivation (read-only compatibility for old v1/v2 messages). */
    private fun legacyKey16(secret: String): SecretKeySpec {
        val padded = (secret + "0123456789abcdef").take(16).toByteArray(Charsets.UTF_8)
        return SecretKeySpec(padded, KEY_ALGORITHM)
    }

    /** Derive a 256-bit key from arbitrary secret material (used for non-ECDH legacy migration only). */
    fun deriveKey32(secret: String, context: String): ByteArray {
        return hkdfSha256(secret.toByteArray(Charsets.UTF_8), context.toByteArray(Charsets.UTF_8), KEY_LEN_32)
    }

    fun hkdfSha256(ikm: ByteArray, info: ByteArray, outLen: Int, salt: ByteArray = ByteArray(32)): ByteArray {
        val prk = hmacSha256(salt, ikm)
        val result = ByteArray(outLen)
        var t = ByteArray(0)
        var pos = 0
        var counter: Byte = 1
        while (pos < outLen) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter)
            t = mac.doFinal()
            val copy = minOf(t.size, outLen - pos)
            System.arraycopy(t, 0, result, pos, copy)
            pos += copy
            counter++
        }
        t.fill(0)
        prk.fill(0)
        return result
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** Encrypt with AES-256-GCM. Fails closed (never returns plaintext). */
    fun encryptV3Gcm(plainText: String, key32: ByteArray, aad: ByteArray = ByteArray(0)): String {
        require(key32.size == KEY_LEN_32) { "Invalid key length" }
        if (plainText.isEmpty()) return plainText
        val iv = ByteArray(GCM_IV_LEN).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, KEY_ALGORITHM), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val ct = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return V3_GCM_PREFIX +
            Base64.getEncoder().encodeToString(iv) + ":" +
            Base64.getEncoder().encodeToString(ct)
    }

    fun decryptV3Gcm(cipherText: String, key32: ByteArray, aad: ByteArray = ByteArray(0)): String {
        require(key32.size == KEY_LEN_32) { "Invalid key length" }
        val body = cipherText.removePrefix(V3_GCM_PREFIX)
        val parts = body.split(":", limit = 2)
        require(parts.size == 2) { "Invalid v3 payload" }
        val iv = Base64.getDecoder().decode(parts[0])
        val ct = Base64.getDecoder().decode(parts[1])
        require(iv.size == GCM_IV_LEN && ct.isNotEmpty()) { "Invalid v3 payload" }
        val cipher = Cipher.getInstance(GCM_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, KEY_ALGORITHM), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    /** Legacy v2 encrypt (kept only for migration compatibility reference; not used for new sends). */
    @Deprecated("Legacy weak derivation. Do not use for new messages.")
    fun encryptV2GcmLegacy(plainText: String, secret: String = DEFAULT_SECRET): String {
        if (plainText.isBlank()) return plainText
        val iv = ByteArray(GCM_IV_LEN).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, legacyKey16(secret), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return V2_GCM_PREFIX +
            Base64.getEncoder().encodeToString(iv) + ":" +
            Base64.getEncoder().encodeToString(ct)
    }

    fun decryptV2GcmLegacy(cipherText: String, secret: String = DEFAULT_SECRET): String {
        val body = cipherText.removePrefix(V2_GCM_PREFIX)
        val parts = body.split(":", limit = 2)
        require(parts.size == 2) { "Invalid v2 payload" }
        val iv = Base64.getDecoder().decode(parts[0])
        val ct = Base64.getDecoder().decode(parts[1])
        require(iv.size == GCM_IV_LEN && ct.isNotEmpty()) { "Invalid v2 payload" }
        val cipher = Cipher.getInstance(GCM_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, legacyKey16(secret), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    /**
     * Encrypt for wire/local storage. New messages MUST use v3 path via [encryptForSend].
     * This wrapper fails closed.
     */
    fun encrypt(plainText: String, secret: String = DEFAULT_SECRET): String {
        if (plainText.isBlank()) return plainText
        // fail-closed: never return plaintext on failure
        val key = deriveKey32(secret, "randooom-v3-compat")
        val aad = "v3|compat".toByteArray(Charsets.UTF_8)
        return encryptV3Gcm(plainText, key, aad)
    }

    @Deprecated("Use decryptAuto/decryptForReceive", ReplaceWith("decryptAuto(cipherText, secret)"))
    fun decrypt(cipherText: String, secret: String = DEFAULT_SECRET): String = decryptAuto(cipherText, secret)

    fun aadForDm(senderPubkey: String, recipientPubkey: String): ByteArray =
        "randooom-dm-v3||".toByteArray(Charsets.UTF_8)

    fun aadForGroup(groupId: String, keyVersion: Int, senderPubkey: String): ByteArray =
        "randooom-group-v3|||".toByteArray(Charsets.UTF_8)

    /** Deterministic legacy identifiers (kept only for reading old messages). */
    @Deprecated("Public deterministic secret. Do not use for new messages.")
    fun secretForPeers(userA: String, userB: String): String {
        val sorted = listOf(userA.trim().lowercase(), userB.trim().lowercase()).sorted()
        return "randooom_v3_e2ee_dm__"
    }

    @Deprecated("Public deterministic secret. Do not use for new messages.")
    fun secretForGroup(groupId: String): String {
        return "randooom_v3_e2ee_group_"
    }

    fun isEncryptedPayload(value: String): Boolean = value.startsWith(V3_GCM_PREFIX) || value.startsWith(V2_GCM_PREFIX)

    /**
     * DM key: ECDH(shared secret) derived from secp256k1 keypair + HKDF-SHA256.
     * Fails closed if ECDH cannot be computed.
     */
    fun dmKey32(localPrivKeyHex: String, localPubkeyHex: String, peerPubkeyHex: String): ByteArray {
        val priv = hexToBytes(localPrivKeyHex)
        val peerPub = hexToBytes(peerPubkeyHex)
        require(priv.size == 32) { "Invalid local private key" }
        require(peerPub.size == 32) { "Invalid peer public key" }
        val shared = secp256k1Ecdh(priv, peerPub)
        val sorted = listOf(localPubkeyHex.trim().lowercase(), peerPubkeyHex.trim().lowercase()).sorted()
        val info = ("randooom-dm-v3|" + sorted[0] + "|" + sorted[1]).toByteArray(Charsets.UTF_8)
        val salt = "randooom-dm-salt-v3".toByteArray(Charsets.UTF_8)
        return try {
            hkdfSha256(shared, info, KEY_LEN_32, salt)
        } finally {
            shared.fill(0)
            priv.fill(0)
        }
    }

    fun encryptDm(plainText: String, localPrivKeyHex: String, localPubkeyHex: String, peerPubkeyHex: String): String {
        val key = dmKey32(localPrivKeyHex, localPubkeyHex, peerPubkeyHex)
        return try {
            encryptV3Gcm(plainText, key, aadForDm(localPubkeyHex, peerPubkeyHex))
        } finally {
            key.fill(0)
        }
    }

    fun decryptDm(cipherText: String, localPrivKeyHex: String, localPubkeyHex: String, peerPubkeyHex: String, senderPubkeyHex: String, recipientPubkeyHex: String): String {
        val key = dmKey32(localPrivKeyHex, localPubkeyHex, peerPubkeyHex)
        return try {
            decryptV3Gcm(cipherText, key, aadForDm(senderPubkeyHex, recipientPubkeyHex))
        } finally {
            key.fill(0)
        }
    }

    private fun localPubFromPriv(priv: ByteArray): String {
        // We only need it for info ordering; caller should pass local pubkey when possible.
        // Fallback: derive via reflection.
        return runCatching {
            val clazz = Class.forName("fr.acinq.secp256k1.Secp256k1")
            val get = clazz.getMethod("get")
            val inst = get.invoke(null)
            val pubCreate = clazz.getMethod("pubkeyCreate", ByteArray::class.java)
            val pub = pubCreate.invoke(inst, priv) as ByteArray
            // compressed pubkey 33 bytes -> x-only? Nostr uses x-only 32 bytes.
            if (pub.size == 33) pub.copyOfRange(1, 33).toHex() else if (pub.size == 65) pub.copyOfRange(1, 33).toHex() else pub.toHex().take(64)
        }.getOrElse { "" }
    }

    private fun secp256k1Ecdh(privKey32: ByteArray, peerPubkeyXOnly32: ByteArray): ByteArray {
        // Nostr pubkeys are x-only (32 bytes). For ECDH we use compressed even key (02 + x).
        val compressed = ByteArray(33)
        compressed[0] = 0x02
        System.arraycopy(peerPubkeyXOnly32, 0, compressed, 1, 32)
        return runCatching {
            val clazz = Class.forName("fr.acinq.secp256k1.Secp256k1")
            val get = clazz.getMethod("get")
            val inst = get.invoke(null)
            // Try pubKeyTweakMul(pubkey, tweak) -> shared point (compressed pubkey bytes)
            val m = clazz.getMethod("pubKeyTweakMul", ByteArray::class.java, ByteArray::class.java)
            val sharedPoint = m.invoke(inst, compressed, privKey32) as ByteArray
            MessageDigest.getInstance("SHA-256").digest(sharedPoint)
        }.getOrElse {
            // Fail closed - no weak fallback for new messages.
            throw IllegalStateException("ECDH secp256k1 tidak tersedia untuk enkripsi DM baru.")
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().lowercase()
        require(clean.length % 2 == 0) { "Invalid hex" }
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    data class EncryptedMedia(
        val cipherBytes: ByteArray,
        val key32: ByteArray,
        val iv12: ByteArray,
        val sha256Hex: String
    )

    fun encryptMediaBytes(plain: ByteArray): EncryptedMedia {
        require(plain.isNotEmpty()) { "Media kosong" }
        val key = ByteArray(KEY_LEN_32).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_LEN).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, KEY_ALGORITHM), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plain)
        val hash = MessageDigest.getInstance("SHA-256").digest(plain).joinToString("") { "%02x".format(it) }
        return EncryptedMedia(ct, key, iv, hash)
    }

    fun decryptMediaBytes(cipherBytes: ByteArray, key32: ByteArray, iv12: ByteArray, expectedSha256Hex: String? = null): ByteArray {
        require(key32.size == KEY_LEN_32) { "Invalid media key" }
        require(iv12.size == GCM_IV_LEN) { "Invalid media iv" }
        val cipher = Cipher.getInstance(GCM_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, KEY_ALGORITHM), GCMParameterSpec(GCM_TAG_BITS, iv12))
        val plain = cipher.doFinal(cipherBytes)
        if (!expectedSha256Hex.isNullOrBlank()) {
            val actual = MessageDigest.getInstance("SHA-256").digest(plain).joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256Hex.trim().lowercase(), ignoreCase = true)) {
                plain.fill(0)
                throw IllegalArgumentException("Media hash mismatch")
            }
        }
        return plain
    }

    /**
     * Decrypt with backward compatibility:
     * - v3: AES-256-GCM with provided 32-byte key + AAD; fail closed to placeholder.
     * - v2: legacy 16-byte AES-GCM read-only; fail closed to placeholder.
     * - v1: legacy ECB read-only (migration only); if not valid legacy ciphertext, return original.
     */
    fun decryptAuto(value: String, secret: String = DEFAULT_SECRET, key32: ByteArray? = null, aad: ByteArray = ByteArray(0)): String {
        if (value.isBlank()) return value
        if (value.startsWith(V3_GCM_PREFIX)) {
            val key = key32 ?: deriveKey32(secret, "randooom-v3-compat")
            val compatAad = "v3|compat".toByteArray(Charsets.UTF_8)
            return runCatching { decryptV3Gcm(value, key, aad) }
                .recoverCatching {
                    // compat: encrypt() stores with fixed "v3|compat" AAD while callers may pass empty AAD.
                    if (!aad.contentEquals(compatAad)) decryptV3Gcm(value, key, compatAad) else throw it
                }
                .getOrElse { DECRYPT_FAIL_PLACEHOLDER }
        }
        if (value.startsWith(V2_GCM_PREFIX)) {
            val primary = runCatching { decryptV2GcmLegacy(value, secret) }.getOrNull()
            if (primary != null) return primary
            if (secret != DEFAULT_SECRET) {
                val fallbackDefault = runCatching { decryptV2GcmLegacy(value, DEFAULT_SECRET) }.getOrNull()
                if (fallbackDefault != null) return fallbackDefault
            }
            return DECRYPT_FAIL_PLACEHOLDER
        }
        val candidate = if (value.any { it == '\n' || it == '\r' || it == ' ' || it == '\t' }) value.filterNot { it.isWhitespace() } else value
        if (candidate.length < 24 || (candidate.length % 4) != 0) return value
        if (!BASE64_REGEX.matches(candidate)) return value
        // Legacy ECB read-only for old messages.
        return runCatching {
            val cipher = Cipher.getInstance(LEGACY_CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, legacyKey16(secret))
            val decodedBytes = Base64.getDecoder().decode(candidate)
            String(cipher.doFinal(decodedBytes), Charsets.UTF_8)
        }.getOrElse {
            runCatching {
                val cipher = Cipher.getInstance(LEGACY_CIPHER)
                cipher.init(Cipher.DECRYPT_MODE, legacyKey16(DEFAULT_SECRET))
                val decodedBytes = Base64.getDecoder().decode(candidate)
                String(cipher.doFinal(decodedBytes), Charsets.UTF_8)
            }.getOrElse {
                // Not a legacy-decodable payload; keep original (likely plaintext historical value).
                value
            }
        }
    }
}
