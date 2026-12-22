package com.sixcy.randooom.nostr

import android.app.ActivityManager
import android.content.Context
import android.util.Base64
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONException

object KeyEncryption {
    const val MIN_PASSWORD_LENGTH = 8
    const val LEGACY_PREFIX = "randooom-ncryptsec:v1:"
    const val PREFIX = LEGACY_PREFIX // compat
    const val NIP49_PREFIX = "ncryptsec1"
    const val LOW_SPEC_LOG_N = 14
    const val STANDARD_LOG_N = 15
    const val MAX_SAFE_DECRYPT_LOG_N = 17

    private const val ITERATIONS = 200_000
    private const val KEY_LEN = 256
    private const val IV_LEN = 12
    private const val SALT_LEN = 16
    private const val GCM_TAG_BYTES = 16
    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")

    private val cryptoMutex = Mutex()

    fun recommendedLogN(context: Context): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        val memClass = am?.memoryClass ?: 256
        val memInfo = ActivityManager.MemoryInfo()
        val totalMem = runCatching { am?.getMemoryInfo(memInfo); memInfo.totalMem }.getOrDefault(0L)
        return if (isLowRam || memClass <= 256 || (totalMem in 1 until 5_000_000_000L)) LOW_SPEC_LOG_N else STANDARD_LOG_N
    }

    suspend fun encryptPrivKeyHexToNip49(privKeyHex: String, password: CharArray, logN: Int = LOW_SPEC_LOG_N): String {
        val cleanHex = privKeyHex.trim().lowercase()
        require(HEX_64_REGEX.matches(cleanHex) && cleanHex.any { it != '0' }) { "Format kunci privat tidak valid." }
        require(password.size >= MIN_PASSWORD_LENGTH) { "Password minimal $MIN_PASSWORD_LENGTH karakter." }
        require(password.any { it.isLetter() } && password.any { it.isDigit() }) {
            "Password harus mengandung kombinasi huruf dan angka."
        }
        require(logN in LOW_SPEC_LOG_N..STANDARD_LOG_N) { "Pengaturan keamanan tidak valid." }
        return cryptoMutex.withLock {
            withContext(Dispatchers.Default) {
                try {
                    Nip49().encrypt(cleanHex, String(password), logN, Nip49.EncryptedInfo.CLIENT_DOES_NOT_TRACK)
                } catch (_: OutOfMemoryError) {
                    throw IllegalStateException("Memori perangkat sedang penuh. Tutup aplikasi lain lalu coba lagi.")
                }
            }
        }
    }

    suspend fun decryptToPrivKeyHex(payload: String, password: CharArray, context: Context? = null): String {
        val clean = payload.trim()
        require(password.isNotEmpty()) { "Password tidak boleh kosong." }
        return cryptoMutex.withLock {
            withContext(Dispatchers.Default) {
                when {
                    clean.startsWith(NIP49_PREFIX) -> decryptNip49ToHex(clean, password, context)
                    clean.startsWith(LEGACY_PREFIX) -> decryptLegacyToHex(clean, password)
                    else -> throw IllegalArgumentException("Format kode cadangan tidak dikenali.")
                }
            }
        }
    }

    private fun decryptNip49ToHex(clean: String, password: CharArray, context: Context?): String {
        val info = Nip49.EncryptedInfo.decodePayload(clean)
            ?: throw IllegalArgumentException("File cadangan rusak atau tidak valid.")
        val logn = info.logn.toInt() and 0xFF
        if (logn > MAX_SAFE_DECRYPT_LOG_N) {
            throw IllegalArgumentException("File cadangan membutuhkan memori lebih besar dari kapasitas perangkat ini.")
        }
        val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        if (isLowRam && logn >= 16) {
            throw IllegalStateException("Memori perangkat terbatas. Tutup aplikasi lain lalu coba lagi.")
        }
        // Rough scrypt memory estimate (v array + working arrays) with JVM overhead margin.
        val estimatedBytes = 128L * (1L shl logn.coerceAtLeast(0)) * 8L * 2L
        val runtime = Runtime.getRuntime()
        val freeHeap = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        if (freeHeap in 1 until estimatedBytes) {
            throw IllegalStateException("Memori perangkat sedang penuh. Tutup aplikasi lain lalu coba lagi.")
        }
        if (am != null) {
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            if (memInfo.availMem in 1 until estimatedBytes) {
                throw IllegalStateException("Memori perangkat sedang penuh. Tutup aplikasi lain lalu coba lagi.")
            }
        }
        try {
            val hex = Nip49().decrypt(clean, String(password)).trim().lowercase()
            require(HEX_64_REGEX.matches(hex) && hex.any { it != '0' }) { "File cadangan rusak atau tidak valid." }
            return hex
        } catch (_: OutOfMemoryError) {
            throw IllegalStateException("Memori perangkat sedang penuh. Tutup aplikasi lain lalu coba lagi.")
        } catch (e: IllegalStateException) {
            if (e.message?.contains("Memori perangkat", ignoreCase = true) == true) throw e
            throw IllegalArgumentException("Password salah atau file cadangan tidak valid.")
        } catch (e: IllegalArgumentException) {
            if (e.message?.contains("Memori perangkat", ignoreCase = true) == true ||
                e.message?.contains("membutuhkan memori", ignoreCase = true) == true
            ) throw e
            throw IllegalArgumentException("Password salah atau file cadangan tidak valid.")
        }
    }

    private fun decryptLegacyToHex(clean: String, password: CharArray): String {
        try {
            val raw = String(Base64.decode(clean.removePrefix(LEGACY_PREFIX), Base64.DEFAULT), Charsets.UTF_8)
            val json = JSONObject(raw)
            val salt = Base64.decode(json.getString("s"), Base64.DEFAULT)
            val iv = Base64.decode(json.getString("i"), Base64.DEFAULT)
            val ct = Base64.decode(json.getString("c"), Base64.DEFAULT)
            require(salt.size == SALT_LEN && iv.size == IV_LEN && ct.size >= GCM_TAG_BYTES) {
                "File cadangan rusak atau tidak lengkap."
            }
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct)
            val nsec = try {
                String(plain, Charsets.UTF_8)
            } finally {
                plain.fill(0)
            }
            val (hrp, bytes) = Nip19.decode(nsec.trim())
            try {
                require(hrp == "nsec" && bytes.size == 32 && bytes.any { it.toInt() != 0 }) {
                    "File cadangan rusak atau tidak valid."
                }
                return bytes.toHexKey().lowercase()
            } finally {
                bytes.fill(0)
            }
        } catch (e: AEADBadTagException) {
            throw IllegalArgumentException("Password salah atau file cadangan tidak valid.")
        } catch (e: JSONException) {
            throw IllegalArgumentException("File cadangan rusak atau tidak valid.")
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("Password salah atau file cadangan tidak valid.")
        } catch (e: IllegalArgumentException) {
            val msg = e.message.orEmpty()
            if (msg.contains("Password salah", true) || msg.contains("rusak", true) || msg.contains("tidak valid", true) || msg.contains("tidak lengkap", true)) throw e
            throw IllegalArgumentException("File cadangan rusak atau tidak valid.")
        }
    }

    // Legacy wrappers (kept for compatibility with existing callers). Avoid on Main thread.
    @Deprecated("Blocking wrapper. Use suspend encryptPrivKeyHexToNip49/decryptToPrivKeyHex off Main thread.")
    fun encryptNsec(nsec: String, password: CharArray): String {
        val cleanNsec = nsec.trim()
        require(cleanNsec.startsWith("nsec1")) { "Format kunci rahasia tidak valid." }
        val (hrp, bytes) = Nip19.decode(cleanNsec)
        val hex = try {
            require(hrp == "nsec" && bytes.size == 32 && bytes.any { it.toInt() != 0 }) { "Format kunci rahasia tidak valid." }
            bytes.toHexKey()
        } finally {
            bytes.fill(0)
        }
        return kotlinx.coroutines.runBlocking { encryptPrivKeyHexToNip49(hex, password, LOW_SPEC_LOG_N) }
    }

    @Deprecated("Blocking wrapper. Use suspend encryptPrivKeyHexToNip49/decryptToPrivKeyHex off Main thread.")
    fun decryptNsec(payload: String, password: CharArray): String {
        val hex = kotlinx.coroutines.runBlocking { decryptToPrivKeyHex(payload, password, null) }
        return Nip19.nsec(hex)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_LEN)
        val bytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            SecretKeySpec(bytes, "AES")
        } finally {
            bytes.fill(0)
        }
    }
}
