package com.sixcy.randooom.backup

object DriveBackupLogic {
    enum class UploadFailure { NEED_RECONNECT, QUOTA_EXCEEDED, NOT_FOUND, RETRY, OTHER }

    fun mapUploadHttpCode(httpCode: Int, body: String?): UploadFailure? {
        if (httpCode in 200..299) return null
        if (httpCode == 401) return UploadFailure.NEED_RECONNECT
        if (httpCode == 403) {
            val b = body.orEmpty()
            return if (b.contains("storageQuotaExceeded") || b.contains("quotaExceeded")) UploadFailure.QUOTA_EXCEEDED else UploadFailure.OTHER
        }
        if (httpCode == 404) return UploadFailure.NOT_FOUND
        if (httpCode == 429 || httpCode >= 500) return UploadFailure.RETRY
        return UploadFailure.OTHER
    }

    enum class WorkerGuardResult { RUN, SKIP_ACCOUNT_MISMATCH, SKIP_NO_PUBKEY }

    fun evaluateWorkerGuard(expectedUid: String, currentFirebaseUid: String, activeUid: String, hasPubkey: Boolean): WorkerGuardResult {
        if (expectedUid.isNotBlank() && (currentFirebaseUid.isBlank() || currentFirebaseUid != expectedUid || activeUid != expectedUid)) {
            return WorkerGuardResult.SKIP_ACCOUNT_MISMATCH
        }
        if (!hasPubkey) return WorkerGuardResult.SKIP_NO_PUBKEY
        return WorkerGuardResult.RUN
    }
}
