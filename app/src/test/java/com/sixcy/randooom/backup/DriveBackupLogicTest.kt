package com.sixcy.randooom.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DriveBackupLogicTest {

    @Test
    fun mapUploadHttpCode_success_returnsNull() {
        assertNull(DriveBackupLogic.mapUploadHttpCode(200, "{}"))
        assertNull(DriveBackupLogic.mapUploadHttpCode(204, null))
    }

    @Test
    fun mapUploadHttpCode_401_needsReconnect() {
        assertEquals(DriveBackupLogic.UploadFailure.NEED_RECONNECT, DriveBackupLogic.mapUploadHttpCode(401, "unauthorized"))
    }

    @Test
    fun mapUploadHttpCode_403_quotaExceeded() {
        val body = """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}"""
        assertEquals(DriveBackupLogic.UploadFailure.QUOTA_EXCEEDED, DriveBackupLogic.mapUploadHttpCode(403, body))
    }

    @Test
    fun mapUploadHttpCode_403_other() {
        assertEquals(DriveBackupLogic.UploadFailure.OTHER, DriveBackupLogic.mapUploadHttpCode(403, "{\"error\":\"forbidden\"}"))
    }

    @Test
    fun mapUploadHttpCode_404_notFound() {
        assertEquals(DriveBackupLogic.UploadFailure.NOT_FOUND, DriveBackupLogic.mapUploadHttpCode(404, "not found"))
    }

    @Test
    fun mapUploadHttpCode_429_and_5xx_retry() {
        assertEquals(DriveBackupLogic.UploadFailure.RETRY, DriveBackupLogic.mapUploadHttpCode(429, "rate limit"))
        assertEquals(DriveBackupLogic.UploadFailure.RETRY, DriveBackupLogic.mapUploadHttpCode(500, "server"))
        assertEquals(DriveBackupLogic.UploadFailure.RETRY, DriveBackupLogic.mapUploadHttpCode(503, "unavailable"))
    }

    @Test
    fun workerGuard_skipsWhenUidMismatch() {
        val r = DriveBackupLogic.evaluateWorkerGuard(
            expectedUid = "uid-a",
            currentFirebaseUid = "uid-b",
            activeUid = "uid-a",
            hasPubkey = true
        )
        assertEquals(DriveBackupLogic.WorkerGuardResult.SKIP_ACCOUNT_MISMATCH, r)
    }

    @Test
    fun workerGuard_skipsWhenLoggedOut() {
        val r = DriveBackupLogic.evaluateWorkerGuard(
            expectedUid = "uid-a",
            currentFirebaseUid = "",
            activeUid = "uid-a",
            hasPubkey = true
        )
        assertEquals(DriveBackupLogic.WorkerGuardResult.SKIP_ACCOUNT_MISMATCH, r)
    }

    @Test
    fun workerGuard_runsWhenUidMatches() {
        val r = DriveBackupLogic.evaluateWorkerGuard(
            expectedUid = "uid-a",
            currentFirebaseUid = "uid-a",
            activeUid = "uid-a",
            hasPubkey = true
        )
        assertEquals(DriveBackupLogic.WorkerGuardResult.RUN, r)
    }

    @Test
    fun workerGuard_skipsNoPubkey() {
        val r = DriveBackupLogic.evaluateWorkerGuard(
            expectedUid = "",
            currentFirebaseUid = "",
            activeUid = "",
            hasPubkey = false
        )
        assertEquals(DriveBackupLogic.WorkerGuardResult.SKIP_NO_PUBKEY, r)
    }
}
