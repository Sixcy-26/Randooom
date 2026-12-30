package com.sixcy.randooom.backup

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

sealed interface KeyBackupState {
    data object NotFound : KeyBackupState
    data class Found(val uid: String, val npub: String, val encryptedNsec: EncryptedNsecPayload) : KeyBackupState
}

class IdentityAlreadyExistsException : IllegalStateException("Identitas akun sudah ada.")
class IdentityConflictException(message: String) : IllegalStateException(message)

interface KeyBackupRepository {
    suspend fun checkBackup(uid: String): KeyBackupState
    suspend fun saveNewIdentity(uid: String, npub: String, payload: EncryptedNsecPayload)
    suspend fun updatePinBackup(uid: String, newPayload: EncryptedNsecPayload)
}

class FirestoreKeyBackupRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : KeyBackupRepository {
    private fun doc(uid: String) = firestore.collection("users").document(uid)

    override suspend fun checkBackup(uid: String): KeyBackupState {
        val snapshot = try {
            withTimeout(12_000L) { doc(uid).get(Source.SERVER).await() }
        } catch (_: Exception) {
            // Fallback untuk jaringan/server tidak stabil agar login tidak menggantung.
            withTimeout(15_000L) { doc(uid).get().await() }
        }
        if (!snapshot.exists()) return KeyBackupState.NotFound
        val data = snapshot.data ?: throw IdentityConflictException("Data cadangan tidak valid.")
        val npub = data["npub"] as? String ?: throw IdentityConflictException("Data cadangan tidak valid.")
        val encMap = data["encryptedNsec"] as? Map<*, *> ?: throw IdentityConflictException("Data cadangan tidak valid.")
        val enc = EncryptedNsecPayload.fromMap(encMap.entries.associate { (k, v) -> k.toString() to v })
        return KeyBackupState.Found(uid = uid, npub = npub, encryptedNsec = enc)
    }

    override suspend fun saveNewIdentity(uid: String, npub: String, payload: EncryptedNsecPayload) {
        val ref = doc(uid)
        firestore.runTransaction { tx ->
            val existing = tx.get(ref)
            if (existing.exists()) throw IdentityAlreadyExistsException()
            tx.set(
                ref,
                mapOf(
                    "npub" to npub,
                    "encryptedNsec" to payload.toMap(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            null
        }.await()
    }

    override suspend fun updatePinBackup(uid: String, newPayload: EncryptedNsecPayload) {
        val ref = doc(uid)
        firestore.runTransaction { tx ->
            val existing = tx.get(ref)
            if (!existing.exists()) throw IdentityConflictException("Cadangan akun tidak ditemukan.")
            tx.update(
                ref,
                mapOf(
                    "encryptedNsec" to newPayload.toMap(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            null
        }.await()
    }
}
