package com.sixcy.randooom.auth

import com.sixcy.randooom.backup.EncryptedNsecPayload
import com.sixcy.randooom.backup.KeyBackupRepository
import com.sixcy.randooom.backup.KeyBackupState
import com.sixcy.randooom.backup.PinBackupCrypto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityGateCoordinatorTest {

    private class FakeRepo : KeyBackupRepository {
        var state: KeyBackupState = KeyBackupState.NotFound
        var checkCalls = 0
        var saveCalls = 0
        var throwOnCheck: Throwable? = null

        override suspend fun checkBackup(uid: String): KeyBackupState {
            checkCalls++
            throwOnCheck?.let { throw it }
            return state
        }

        override suspend fun saveNewIdentity(uid: String, npub: String, payload: EncryptedNsecPayload) {
            saveCalls++
            state = KeyBackupState.Found(uid, npub, payload)
        }

        override suspend fun updatePinBackup(uid: String, newPayload: EncryptedNsecPayload) {
            val current = state as? KeyBackupState.Found ?: error("not found")
            state = current.copy(encryptedNsec = newPayload)
        }
    }

    @Test
    fun local_key_exists_goes_ready_without_pin_and_without_generate() = runBlocking {
        val repo = FakeRepo()
        var generateCalls = 0
        var bindCalls = 0
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { true },
            loadLocalKey = { true },
            generateKeyMaterial = { generateCalls++; "npub1local" to "nsec1local" },
            storeNsecForUid = { _, _ -> "npub1local" },
            bindAfterReady = { _, _ -> bindCalls++; Result.success(Unit) }
        )

        gate.onFirebaseSignedIn("uid1")

        val s = gate.state.value
        assertTrue(s is IdentityGateState.Ready)
        assertEquals(0, generateCalls)
        assertEquals(0, repo.checkCalls)
        assertEquals(1, bindCalls)
    }

    @Test
    fun firestore_not_found_goes_to_needs_new_pin_without_generate() = runBlocking {
        val repo = FakeRepo().apply { state = KeyBackupState.NotFound }
        var generateCalls = 0
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { false },
            loadLocalKey = { false },
            generateKeyMaterial = { generateCalls++; "npub1new" to "nsec1new" },
            storeNsecForUid = { _, _ -> "npub1new" },
            bindAfterReady = { _, _ -> Result.success(Unit) }
        )

        gate.onFirebaseSignedIn("uid1")

        assertTrue(gate.state.value is IdentityGateState.NeedsNewPin)
        assertEquals(0, generateCalls)
    }

    @Test
    fun firestore_error_goes_retryable_and_does_not_generate() = runBlocking {
        val repo = FakeRepo().apply { throwOnCheck = RuntimeException("network") }
        var generateCalls = 0
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { false },
            loadLocalKey = { false },
            generateKeyMaterial = { generateCalls++; "npub1new" to "nsec1new" },
            storeNsecForUid = { _, _ -> "npub1new" },
            bindAfterReady = { _, _ -> Result.success(Unit) }
        )

        gate.onFirebaseSignedIn("uid1")

        assertTrue(gate.state.value is IdentityGateState.RetryableError)
        assertEquals(0, generateCalls)
    }

    @Test
    fun found_goes_to_unlock_and_wrong_pin_rejected() = runBlocking {
        val uid = "uid1"
        val npub = "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0z2k8a"
        val nsec = "nsec1secretvalue"
        val payload = PinBackupCrypto.encryptNsec(uid, npub, nsec, "123456".toCharArray())
        val repo = FakeRepo().apply { state = KeyBackupState.Found(uid, npub, payload) }
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { false },
            loadLocalKey = { false },
            generateKeyMaterial = { "npub1new" to "nsec1new" },
            storeNsecForUid = { _, _ -> npub },
            bindAfterReady = { _, _ -> Result.success(Unit) }
        )

        gate.onFirebaseSignedIn(uid)
        assertTrue(gate.state.value is IdentityGateState.NeedsUnlockPin)

        gate.submitUnlockPin(uid, "000000".toCharArray())
        val s = gate.state.value
        assertTrue(s is IdentityGateState.NeedsUnlockPin)
        assertEquals("PIN salah. Coba lagi.", (s as IdentityGateState.NeedsUnlockPin).errorMessage)
    }

    @Test
    fun five_wrong_pins_trigger_lockout() = runBlocking {
        val uid = "uid1"
        val npub = "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0z2k8a"
        val nsec = "nsec1secretvalue"
        val payload = PinBackupCrypto.encryptNsec(uid, npub, nsec, "123456".toCharArray())
        val repo = FakeRepo().apply { state = KeyBackupState.Found(uid, npub, payload) }
        var now = 1_000_000L
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { false },
            loadLocalKey = { false },
            generateKeyMaterial = { "npub1new" to "nsec1new" },
            storeNsecForUid = { _, _ -> npub },
            bindAfterReady = { _, _ -> Result.success(Unit) },
            nowMs = { now }
        )

        gate.onFirebaseSignedIn(uid)
        repeat(5) { gate.submitUnlockPin(uid, "000000".toCharArray()) }
        val s = gate.state.value as IdentityGateState.NeedsUnlockPin
        assertEquals(5, s.failedAttempts)
        assertTrue(s.lockedUntilMs > now)

        gate.submitUnlockPin(uid, "123456".toCharArray())
        val locked = gate.state.value as IdentityGateState.NeedsUnlockPin
        assertTrue(locked.errorMessage?.contains("Terlalu banyak percobaan") == true)
    }

    @Test
    fun not_found_then_save_creates_backup_after_pin() = runBlocking {
        val repo = FakeRepo().apply { state = KeyBackupState.NotFound }
        var generateCalls = 0
        var stored = ""
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { false },
            loadLocalKey = { false },
            generateKeyMaterial = { generateCalls++; "npub1new" to "nsec1newsecret" },
            storeNsecForUid = { _, nsec -> stored = nsec; "npub1new" },
            bindAfterReady = { _, _ -> Result.success(Unit) }
        )

        gate.onFirebaseSignedIn("uid1")
        assertTrue(gate.state.value is IdentityGateState.NeedsNewPin)
        assertEquals(0, generateCalls)

        gate.submitNewPin("uid1", "123456".toCharArray(), "123456".toCharArray())
        assertTrue(gate.state.value is IdentityGateState.Ready)
        assertEquals(1, generateCalls)
        assertEquals(1, repo.saveCalls)
        assertEquals("nsec1newsecret", stored)
    }

    @Test
    fun found_but_imported_npub_mismatch_is_rejected() = runBlocking {
        val uid = "uid1"
        val npub = "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0z2k8a"
        val nsec = "nsec1secretvalue"
        val payload = PinBackupCrypto.encryptNsec(uid, npub, nsec, "123456".toCharArray())
        val repo = FakeRepo().apply { state = KeyBackupState.Found(uid, npub, payload) }
        val gate = IdentityGateCoordinator(
            backupRepo = repo,
            hasLocalKey = { false },
            loadLocalKey = { false },
            generateKeyMaterial = { "npub1new" to "nsec1new" },
            storeNsecForUid = { _, _ -> "npub1different" },
            bindAfterReady = { _, _ -> Result.success(Unit) }
        )

        gate.onFirebaseSignedIn(uid)
        gate.submitUnlockPin(uid, "123456".toCharArray())
        val s = gate.state.value
        assertTrue(s is IdentityGateState.RetryableError)
    }
}
