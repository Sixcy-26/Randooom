package com.sixcy.randooom.auth

import com.sixcy.randooom.backup.EncryptedNsecPayload
import com.sixcy.randooom.backup.KeyBackupRepository
import com.sixcy.randooom.backup.IdentityAlreadyExistsException
import com.sixcy.randooom.backup.InvalidPinException
import com.sixcy.randooom.backup.KeyBackupState
import com.sixcy.randooom.backup.PinBackupCrypto
import com.sixcy.randooom.nostr.Nip19
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import kotlin.math.min

sealed interface IdentityGateState {
    data object Idle : IdentityGateState
    data object Checking : IdentityGateState
    data object NeedsNewPin : IdentityGateState
    data class NeedsUnlockPin(
        val uid: String,
        val npub: String,
        val encryptedNsec: EncryptedNsecPayload,
        val errorMessage: String? = null,
        val lockedUntilMs: Long = 0L,
        val failedAttempts: Int = 0
    ) : IdentityGateState
    data class Ready(val uid: String, val npub: String, val bindWarning: String? = null) : IdentityGateState
    data class RetryableError(val message: String) : IdentityGateState
}

class IdentityGateCoordinator(
    private val backupRepo: KeyBackupRepository,
    private val hasLocalKey: (uid: String) -> Boolean,
    private val loadLocalKey: (uid: String) -> Boolean,
    private val generateKeyMaterial: () -> Pair<String, String>, // (npub, nsec)
    private val storeNsecForUid: (uid: String, nsec: String) -> String, // returns npub
    private val bindAfterReady: suspend (uid: String, npub: String) -> Result<Unit>,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val _state = MutableStateFlow<IdentityGateState>(IdentityGateState.Idle)
    val state: StateFlow<IdentityGateState> = _state.asStateFlow()

    private var failedPinAttempts: Int = 0
    private var lockUntilMs: Long = 0L
    private var currentUid: String? = null

    fun reset() {
        _state.value = IdentityGateState.Idle
        failedPinAttempts = 0
        lockUntilMs = 0L
        currentUid = null
    }

    suspend fun onFirebaseSignedIn(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) {
            _state.value = IdentityGateState.RetryableError("Sesi akun tidak valid. Silakan masuk lagi.")
            return
        }
        if (currentUid != cleanUid) {
            failedPinAttempts = 0
            lockUntilMs = 0L
        }
        currentUid = cleanUid
        _state.value = IdentityGateState.Checking

        try {
            if (hasLocalKey(cleanUid)) {
                val loaded = runCatching { withTimeout(15_000L) { loadLocalKey(cleanUid) } }.getOrDefault(false)
                if (loaded) {
                    val bind = runCatching { withTimeout(20_000L) { bindAfterReady(cleanUid, "") } }.getOrElse { Result.failure(it) }
                    _state.value = IdentityGateState.Ready(cleanUid, npub = "", bindWarning = bind.exceptionOrNull()?.message)
                    return
                }
                _state.value = IdentityGateState.RetryableError("Kunci akun di perangkat ini tidak bisa dibuka. Coba lagi.")
                return
            }

            val backupState = try {
                withTimeout(20_000L) { backupRepo.checkBackup(cleanUid) }
            } catch (_: TimeoutCancellationException) {
                _state.value = IdentityGateState.RetryableError("Pemeriksaan akun terlalu lama. Periksa koneksi internet lalu coba lagi.")
                return
            } catch (_: Exception) {
                _state.value = IdentityGateState.RetryableError("Tidak bisa memeriksa cadangan akun. Periksa koneksi internet lalu coba lagi.")
                return
            }

            when (backupState) {
                is KeyBackupState.NotFound -> _state.value = IdentityGateState.NeedsNewPin
                is KeyBackupState.Found -> _state.value = IdentityGateState.NeedsUnlockPin(
                    uid = cleanUid,
                    npub = backupState.npub,
                    encryptedNsec = backupState.encryptedNsec,
                    failedAttempts = failedPinAttempts,
                    lockedUntilMs = lockUntilMs
                )
            }
        } catch (_: TimeoutCancellationException) {
            _state.value = IdentityGateState.RetryableError("Menyiapkan akun terlalu lama. Periksa koneksi internet lalu coba lagi.")
        } catch (_: Exception) {
            _state.value = IdentityGateState.RetryableError("Gagal menyiapkan akun. Coba lagi.")
        }
    }

    suspend fun submitNewPin(uid: String, pin: CharArray, confirmPin: CharArray) {
        val cleanUid = uid.trim()
        if (_state.value !is IdentityGateState.NeedsNewPin) return
        if (cleanUid.isBlank()) { _state.value = IdentityGateState.RetryableError("Sesi akun tidak valid. Silakan masuk lagi."); pin.fill('\u0000'); confirmPin.fill('\u0000'); return }
        try {
            if (!pin.contentEquals(confirmPin)) throw IllegalArgumentException("PIN dan konfirmasi PIN tidak sama.")
            if (pin.size < PinBackupCrypto.MIN_PIN_LEN) throw IllegalArgumentException("PIN minimal ${PinBackupCrypto.MIN_PIN_LEN} karakter.")

            _state.value = IdentityGateState.Checking
            val (npub, nsec) = generateKeyMaterial()
            val payload = PinBackupCrypto.encryptNsec(cleanUid, npub, nsec, pin)

            try {
                withTimeout(30_000L) { backupRepo.saveNewIdentity(cleanUid, npub, payload) }
            } catch (_: IdentityAlreadyExistsException) {
                onFirebaseSignedIn(cleanUid)
                return
            } catch (_: Exception) {
                // Jika server sebenarnya sudah menyimpan tapi respons gagal, cek ulang agar tidak buat identitas baru.
                val recheck = runCatching { withTimeout(15_000L) { backupRepo.checkBackup(cleanUid) } }.getOrNull()
                if (recheck is KeyBackupState.Found) {
                    _state.value = IdentityGateState.NeedsUnlockPin(
                        uid = cleanUid,
                        npub = recheck.npub,
                        encryptedNsec = recheck.encryptedNsec,
                        errorMessage = "Cadangan akun sudah tersimpan. Masukkan PIN yang tadi kamu buat.",
                        failedAttempts = failedPinAttempts,
                        lockedUntilMs = lockUntilMs
                    )
                    return
                }
                _state.value = IdentityGateState.RetryableError("Cadangan akun belum tersimpan. Periksa koneksi internet lalu coba lagi.")
                return
            }

            val storedNpub = runCatching { storeNsecForUid(cleanUid, nsec) }.getOrElse {
                _state.value = IdentityGateState.RetryableError("Gagal menyimpan kunci akun di perangkat ini. Coba lagi.")
                return
            }
            if (storedNpub != npub) {
                _state.value = IdentityGateState.RetryableError("Kunci akun tidak cocok. Coba lagi.")
                return
            }

            val bind = runCatching { withTimeout(20_000L) { bindAfterReady(cleanUid, npub) } }.getOrElse { Result.failure(it) }
            failedPinAttempts = 0
            lockUntilMs = 0L
            _state.value = IdentityGateState.Ready(cleanUid, npub = npub, bindWarning = bind.exceptionOrNull()?.message)
        } catch (e: IllegalArgumentException) {
            _state.value = IdentityGateState.NeedsNewPin
            throw e
        } catch (e: Exception) {
            _state.value = IdentityGateState.RetryableError("Gagal menyiapkan akun. Coba lagi.")
            return
        } finally {
            pin.fill('\u0000')
            confirmPin.fill('\u0000')
        }
    }

    suspend fun submitUnlockPin(uid: String, pin: CharArray) {
        val current = _state.value as? IdentityGateState.NeedsUnlockPin ?: return
        if (current.uid != uid) { pin.fill('\u0000'); return }
        val now = nowMs()
        if (lockUntilMs > now) {
            _state.value = current.copy(errorMessage = "Terlalu banyak percobaan. Coba lagi sebentar.", lockedUntilMs = lockUntilMs, failedAttempts = failedPinAttempts)
            pin.fill('\u0000')
            return
        }
        if (pin.size < PinBackupCrypto.MIN_PIN_LEN) {
            _state.value = current.copy(errorMessage = "PIN minimal ${PinBackupCrypto.MIN_PIN_LEN} karakter.", lockedUntilMs = lockUntilMs, failedAttempts = failedPinAttempts)
            pin.fill('\u0000')
            return
        }
        _state.value = IdentityGateState.Checking
        try {
            val nsec = try {
                PinBackupCrypto.decryptNsec(uid, current.npub, current.encryptedNsec, pin)
            } catch (_: InvalidPinException) {
                failedPinAttempts += 1
                lockUntilMs = if (failedPinAttempts >= 5) nowMs() + cooldownMs(failedPinAttempts) else 0L
                _state.value = current.copy(
                    errorMessage = "PIN salah. Coba lagi.",
                    failedAttempts = failedPinAttempts,
                    lockedUntilMs = lockUntilMs
                )
                return
            } catch (_: Exception) {
                _state.value = IdentityGateState.RetryableError("Cadangan akun tidak bisa dibuka. Coba lagi.")
                return
            }

            val importedNpub = runCatching { storeNsecForUid(uid, nsec) }.getOrElse {
                _state.value = IdentityGateState.RetryableError("Kunci cadangan tidak bisa dipulihkan di perangkat ini. Coba lagi.")
                return
            }
            if (importedNpub != current.npub) {
                _state.value = IdentityGateState.RetryableError("Cadangan akun tidak cocok. Hubungi dukungan aplikasi.")
                return
            }
            val bind = runCatching { withTimeout(20_000L) { bindAfterReady(uid, importedNpub) } }.getOrElse { Result.failure(it) }
            failedPinAttempts = 0
            lockUntilMs = 0L
            _state.value = IdentityGateState.Ready(uid, npub = importedNpub, bindWarning = bind.exceptionOrNull()?.message)
        } finally {
            pin.fill('\u0000')
        }
    }

    suspend fun changePin(uid: String, currentPin: CharArray, newPin: CharArray, confirmNewPin: CharArray) {
        require(uid.isNotBlank()) { "Sesi akun tidak valid." }
        try {
            if (!newPin.contentEquals(confirmNewPin)) throw IllegalArgumentException("PIN baru dan konfirmasi tidak sama.")
            if (newPin.size < PinBackupCrypto.MIN_PIN_LEN) throw IllegalArgumentException("PIN minimal ${PinBackupCrypto.MIN_PIN_LEN} karakter.")
            val backup = when (val s = backupRepo.checkBackup(uid)) {
                is KeyBackupState.Found -> s
                KeyBackupState.NotFound -> throw IllegalStateException("Cadangan akun belum ditemukan.")
            }
            val nsec = PinBackupCrypto.decryptNsec(uid, backup.npub, backup.encryptedNsec, currentPin)
            // Validasi lokal: nsec cocok dengan npub cadangan
            val derived = normalizeToNpub(nsec)
            if (derived != backup.npub) throw IllegalStateException("Cadangan akun tidak cocok.")
            val newPayload = PinBackupCrypto.encryptNsec(uid, backup.npub, nsec, newPin)
            backupRepo.updatePinBackup(uid, newPayload)
        } finally {
            currentPin.fill('\u0000')
            newPin.fill('\u0000')
            confirmNewPin.fill('\u0000')
        }
    }

    companion object {
        fun normalizeToNpub(nsecOrHex: String): String {
            val raw = nsecOrHex.trim()
            return if (raw.startsWith("nsec1")) {
                val (hrp, bytes) = Nip19.decode(raw)
                require(hrp == "nsec") { "Kunci akun tidak valid." }
                Nip19.npub(bytes.joinToString("") { "%02x".format(it) })
            } else {
                val hex = raw.lowercase()
                require(Regex("^[0-9a-f]{64}$").matches(hex)) { "Kunci akun tidak valid." }
                Nip19.npub(hex)
            }
        }

        fun normalizeToPrivHex(nsecOrHex: String): String {
            val raw = nsecOrHex.trim()
            return if (raw.startsWith("nsec1")) {
                val (hrp, bytes) = Nip19.decode(raw)
                require(hrp == "nsec") { "Kunci akun tidak valid." }
                bytes.joinToString("") { "%02x".format(it) }
            } else {
                val hex = raw.lowercase()
                require(Regex("^[0-9a-f]{64}$").matches(hex)) { "Kunci akun tidak valid." }
                hex
            }
        }
    }

    /** Untuk akun lokal lama yang belum punya cadangan cloud: buat cadangan baru dari nsec lokal. */
    suspend fun createBackupForLoadedKey(uid: String, npub: String, nsec: String, newPin: CharArray, confirmNewPin: CharArray) {
        require(uid.isNotBlank()) { "Sesi akun tidak valid." }
        try {
            if (!newPin.contentEquals(confirmNewPin)) throw IllegalArgumentException("PIN baru dan konfirmasi tidak sama.")
            if (newPin.size < PinBackupCrypto.MIN_PIN_LEN) throw IllegalArgumentException("PIN minimal 6 karakter.")
            val payload = PinBackupCrypto.encryptNsec(uid, npub, nsec, newPin)
            backupRepo.saveNewIdentity(uid, npub, payload)
        } finally {
            newPin.fill('\u0000')
            confirmNewPin.fill('\u0000')
        }
    }

    private fun cooldownMs(attempts: Int): Long {
        val step = (attempts - 5).coerceAtLeast(0)
        val base = 30_000L
        val factor = 1L shl min(step, 4)
        return min(base * factor, 15 * 60_000L)
    }
}
