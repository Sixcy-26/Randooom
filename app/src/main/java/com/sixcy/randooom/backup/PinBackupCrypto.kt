package com.sixcy.randooom.backup

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class InvalidPinException(message: String = "PIN salah.") : IllegalArgumentException(message)

data class EncryptedNsecPayload(
    val version: Int = 1,
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = 210_000,
    val salt: String,
    val iv: String,
    val ciphertext: String
) {
    fun toMap(): Map<String, Any> = mapOf(
        "version" to version,
        "kdf" to kdf,
        "iterations" to iterations,
        "salt" to salt,
        "iv" to iv,
        "ciphertext" to ciphertext
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): EncryptedNsecPayload {
            val version = (map["version"] as? Number)?.toInt() ?: error("Format cadangan tidak valid.")
            val kdf = map["kdf"] as? String ?: error("Format cadangan tidak valid.")
            val iterations = (map["iterations"] as? Number)?.toInt() ?: error("Format cadangan tidak valid.")
            val salt = map["salt"] as? String ?: error("Format cadangan tidak valid.")
            val iv = map["iv"] as? String ?: error("Format cadangan tidak valid.")
            val ciphertext = map["ciphertext"] as? String ?: error("Format cadangan tidak valid.")
            return EncryptedNsecPayload(version, kdf, iterations, salt, iv, ciphertext)
        }
    }
}

object PinBackupCrypto {
    const val VERSION: Int = 1
    const val KDF: String = "PBKDF2WithHmacSHA256"
    const val ITERATIONS: Int = 210_000
    const val MIN_ITERATIONS: Int = 100_000
    const val MAX_ITERATIONS: Int = 1_000_000
    const val MIN_PIN_LEN: Int = 6

    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"

    fun encryptNsec(uid: String, npub: String, nsec: String, pin: CharArray): EncryptedNsecPayload {
        require(pin.size >= MIN_PIN_LEN) { "PIN minimal 6 karakter." }
        require(uid.isNotBlank() && npub.isNotBlank() && nsec.isNotBlank()) { "Data cadangan tidak valid." }
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val plain = nsec.toByteArray(Charsets.UTF_8)
        var keyBytes: ByteArray? = null
        try {
            keyBytes = deriveKey(pin, salt, ITERATIONS)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad(uid, npub))
            val ct = cipher.doFinal(plain)
            return EncryptedNsecPayload(
                version = VERSION,
                kdf = KDF,
                iterations = ITERATIONS,
                salt = Base64.getEncoder().withoutPadding().encodeToString(salt),
                iv = Base64.getEncoder().withoutPadding().encodeToString(iv),
                ciphertext = Base64.getEncoder().withoutPadding().encodeToString(ct)
            )
        } finally {
            plain.fill(0)
            keyBytes?.fill(0)
        }
    }

    fun decryptNsec(uid: String, npub: String, payload: EncryptedNsecPayload, pin: CharArray): String {
        require(pin.size >= MIN_PIN_LEN) { "PIN minimal 6 karakter." }
        require(payload.version == VERSION) { "Versi cadangan tidak didukung." }
        require(payload.kdf == KDF) { "Format cadangan tidak didukung." }
        require(payload.iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Parameter cadangan tidak valid." }

        val salt = decodeB64(payload.salt)
        val iv = decodeB64(payload.iv)
        val ct = decodeB64(payload.ciphertext)
        require(salt.isNotEmpty()) { "Data cadangan tidak valid." }
        require(iv.size == IV_LEN) { "Data cadangan tidak valid." }
        require(ct.isNotEmpty()) { "Data cadangan tidak valid." }

        var keyBytes: ByteArray? = null
        var plain: ByteArray? = null
        try {
            keyBytes = deriveKey(pin, salt, payload.iterations)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad(uid, npub))
            plain = cipher.doFinal(ct)
            val out = String(plain, Charsets.UTF_8)
            require(out.isNotBlank()) { "Data cadangan tidak valid." }
            return out
        } catch (_: AEADBadTagException) {
            throw InvalidPinException("PIN salah atau cadangan tidak cocok.")
        } catch (e: InvalidPinException) {
            throw e
        } catch (_: Exception) {
            throw IllegalArgumentException("Data cadangan tidak valid.")
        } finally {
            plain?.fill(0)
            keyBytes?.fill(0)
        }
    }

    internal fun deriveKey(pin: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Parameter cadangan tidak valid." }
        require(salt.isNotEmpty()) { "Data cadangan tidak valid." }

        val pinBytes = charArrayToUtf8Bytes(pin)
        val mac = Mac.getInstance("HmacSHA256")
        var u: ByteArray? = null
        var t: ByteArray? = null
        var blockInput: ByteArray? = null
        try {
            mac.init(SecretKeySpec(pinBytes, "HmacSHA256"))
            val hLen = mac.macLength
            val dkLen = KEY_BITS / 8
            val blockCount = (dkLen + hLen - 1) / hLen
            val dk = ByteArray(blockCount * hLen)
            blockInput = ByteArray(salt.size + 4)

            for (block in 1..blockCount) {
                System.arraycopy(salt, 0, blockInput, 0, salt.size)
                blockInput[salt.size] = ((block ushr 24) and 0xff).toByte()
                blockInput[salt.size + 1] = ((block ushr 16) and 0xff).toByte()
                blockInput[salt.size + 2] = ((block ushr 8) and 0xff).toByte()
                blockInput[salt.size + 3] = (block and 0xff).toByte()

                u = mac.doFinal(blockInput)
                t = u.copyOf()
                for (i in 2..iterations) {
                    u = mac.doFinal(u)
                    for (j in t.indices) {
                        t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                    }
                }
                System.arraycopy(t, 0, dk, (block - 1) * hLen, hLen)
            }

            return if (dk.size == dkLen) dk else dk.copyOf(dkLen).also { dk.fill(0) }
        } finally {
            pinBytes.fill(0)
            blockInput?.fill(0)
            u?.fill(0)
            t?.fill(0)
        }
    }

    private fun aad(uid: String, npub: String): ByteArray = ("randooom2|" + uid + "|" + npub).toByteArray(Charsets.UTF_8)

    private fun charArrayToUtf8Bytes(chars: CharArray): ByteArray {
        val charBuffer = CharBuffer.wrap(chars)
        val encoder = Charsets.UTF_8.newEncoder()
        val byteBuffer = encoder.encode(charBuffer)
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        // best-effort clear buffers
        if (byteBuffer.hasArray()) {
            byteBuffer.array().fill(0)
        } else {
            val zeros = ByteArray(bytes.size)
            byteBuffer.rewind()
            byteBuffer.put(zeros)
        }
        return bytes
    }

    private fun decodeB64(value: String): ByteArray {
        return try {
            Base64.getDecoder().decode(value)
        } catch (_: Exception) {
            Base64.getMimeDecoder().decode(value)
        }
    }
}
