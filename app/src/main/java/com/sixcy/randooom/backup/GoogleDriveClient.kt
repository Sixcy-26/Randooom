package com.sixcy.randooom.backup

import android.app.PendingIntent
import android.content.Context
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Deprecated("Google Drive backup dinonaktifkan. Gunakan cadangan PIN Firestore.")
object GoogleDriveClient {
    private const val TAG = "GoogleDriveClient"
    const val SCOPE_APP_DATA = "https://www.googleapis.com/auth/drive.appdata"
    private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD_MULTIPART_URL = "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart"
    private const val UPLOAD_MULTIPART_PATCH = "https://www.googleapis.com/upload/drive/v3/files/%s?uploadType=multipart"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    data class AuthResult(
        val status: AuthStatus,
        val accessToken: String? = null,
        val email: String? = null,
        val pendingIntent: PendingIntent? = null
    )

    enum class AuthStatus { AUTHORIZED, NEEDS_REAUTH, FAILED }

    /**
     * Best-effort silent/background authorization.
     * If user consent/UI is required, returns NEEDS_REAUTH (no UI launched).
     */
    suspend fun authorizeSilent(context: Context): AuthResult = withContext(Dispatchers.IO) {
        runCatching {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SCOPE_APP_DATA)))
                .build()
            val result = Tasks.await(Identity.getAuthorizationClient(context).authorize(request))
            fromResult(result)
        }.getOrElse { e ->
            Log.w(TAG, "authorizeSilent failed: ")
            AuthResult(AuthStatus.NEEDS_REAUTH)
        }
    }

    /**
     * Interactive authorization from UI. Caller may launch pendingIntent if returned.
     */
    suspend fun authorizeInteractive(context: Context): AuthResult = withContext(Dispatchers.IO) {
        runCatching {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SCOPE_APP_DATA)))
                .build()
            val result = Tasks.await(Identity.getAuthorizationClient(context).authorize(request))
            fromResult(result)
        }.getOrElse { e ->
            Log.w(TAG, "authorizeInteractive failed: ")
            AuthResult(AuthStatus.FAILED)
        }
    }

    fun fromIntent(context: Context, data: android.content.Intent?): AuthResult {
        return runCatching {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            fromResult(result)
        }.getOrElse { e ->
            Log.w(TAG, "fromIntent failed: ")
            AuthResult(AuthStatus.FAILED)
        }
    }

    private fun fromResult(result: AuthorizationResult): AuthResult {
        val token = result.accessToken?.trim().orEmpty()
        if (token.isNotBlank()) {
            val email = runCatching { result.toGoogleSignInAccount()?.email }.getOrNull()
                ?: runCatching {
                    // some versions expose account email differently; avoid crashing
                    val m = result.javaClass.methods.firstOrNull { it.name == "getAccount" && it.parameterCount == 0 }
                    (m?.invoke(result) as? android.accounts.Account)?.name
                }.getOrNull()
            return AuthResult(AuthStatus.AUTHORIZED, accessToken = token, email = email)
        }
        val pending = result.pendingIntent
        return if (pending != null) AuthResult(AuthStatus.NEEDS_REAUTH, pendingIntent = pending)
        else AuthResult(AuthStatus.NEEDS_REAUTH)
    }

    suspend fun clearAuthState(context: Context, accessToken: String?) {
        withContext(Dispatchers.IO) {
            // Best-effort local clear only; token revocation is handled by Google account settings.
            // Avoid hard dependency on ClearTokenRequest API shape across auth versions.
            context.getSharedPreferences(BackupSnapshotBuilder.PREFS_BACKUP, Context.MODE_PRIVATE)
                .edit().remove(BackupSnapshotBuilder.KEY_CONNECTED).remove(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL).apply()
        }
    }

    data class DriveFile(val id: String, val name: String, val sizeBytes: Long, val modifiedTime: String?, val appProperties: Map<String, String> = emptyMap())

    suspend fun listBackups(accessToken: String, nameFilter: String): List<DriveFile> = withContext(Dispatchers.IO) {
        val q = "name = '${nameFilter.replace("'", "")}' and 'appDataFolder' in parents and trashed = false"
        val url = FILES_URL + "?spaces=appDataFolder&q=" + URLEncoder.encode(q, "UTF-8") +
            "&fields=" + URLEncoder.encode("files(id,name,size,modifiedTime,appProperties)", "UTF-8") +
            "&orderBy=modifiedTime%20desc&pageSize=10"
        val res = executeRequestWith401Retry(accessToken, acceptNoBody = false) { token ->
            Request.Builder().url(url).addHeader("Authorization", "Bearer $token").get().build()
        }
        if (!res.success) return@withContext emptyList()
        val body = res.body ?: return@withContext emptyList()
        val files = runCatching { JSONObject(body).optJSONArray("files") }.getOrNull() ?: return@withContext emptyList()
        buildList {
            for (i in 0 until files.length()) {
                val o = files.optJSONObject(i) ?: continue
                val props = mutableMapOf<String, String>()
                val p = o.optJSONObject("appProperties")
                if (p != null) p.keys().forEach { k -> props[k] = p.optString(k, "") }
                add(DriveFile(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    sizeBytes = o.optLong("size", 0L),
                    modifiedTime = o.optString("modifiedTime", "").ifBlank { null },
                    appProperties = props
                ))
            }
        }.filter { it.id.isNotBlank() }
    }

    suspend fun downloadBackup(accessToken: String, fileId: String): String? = withContext(Dispatchers.IO) {
        val url = "$FILES_URL/${fileId}?alt=media"
        val res = executeRequestWith401Retry(accessToken, acceptNoBody = false) { token ->
            Request.Builder().url(url).addHeader("Authorization", "Bearer $token").get().build()
        }
        if (!res.success) return@withContext null
        res.body
    }

    suspend fun deleteBackup(accessToken: String, fileId: String): Boolean = withContext(Dispatchers.IO) {
        val url = "$FILES_URL/${fileId}"
        val res = executeRequestWith401Retry(accessToken, acceptNoBody = true) { token ->
            Request.Builder().url(url).addHeader("Authorization", "Bearer $token").delete().build()
        }
        res.success || res.httpCode == 404
    }

    /**
     * Atomic-ish swap: upload new file first, verify success, then delete old files for same account.
     */
    suspend fun uploadBackupAtomic(
        accessToken: String,
        fileName: String,
        fileContent: String,
        pubkeyHash: String
    ): UploadResult = withContext(Dispatchers.IO) {
        val metadata = JSONObject().apply {
            put("name", fileName)
            put("parents", org.json.JSONArray().put("appDataFolder"))
            put("appProperties", JSONObject().apply {
                put("pubkey_hash", pubkeyHash)
                put("format", BackupEncryptionV2.FORMAT_V2)
            })
        }.toString()

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("metadata", null, metadata.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addFormDataPart("file", fileName, fileContent.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        val upload = executeRequestWith401Retry(accessToken, acceptNoBody = false) { token ->
            Request.Builder().url(UPLOAD_MULTIPART_URL).addHeader("Authorization", "Bearer $token").post(multipartBody).build()
        }
        if (upload.httpCode == 401) return@withContext UploadResult(false, needsReauth = true)
        if (upload.httpCode == 403 && (upload.body.orEmpty().contains("storageQuotaExceeded") || upload.body.orEmpty().contains("quotaExceeded"))) {
            return@withContext UploadResult(false, quotaExceeded = true)
        }
        if (!upload.success) {
            Log.w(TAG, "upload failed stage=upload http=${upload.httpCode}")
            return@withContext UploadResult(false)
        }
        val newId = runCatching { JSONObject(upload.body.orEmpty()).optString("id") }.getOrNull().orEmpty()
        if (newId.isBlank()) {
            Log.w(TAG, "upload failed stage=missing_id http=")
            return@withContext UploadResult(false)
        }

        // Delete old backups for same account hash (best effort), except the new one.
        val oldFiles = listBackups(accessToken, pubkeyHash).filter { it.id != newId }
        for (old in oldFiles) {
            val del = executeRequestWith401Retry(accessToken, acceptNoBody = true) { token ->
                Request.Builder().url("/").addHeader("Authorization", "Bearer ").delete().build()
            }
            if (!del.success && del.httpCode != 404) {
                Log.w(TAG, "cleanup old backup failed stage=delete http=")
            }
        }
        UploadResult(true, fileId = newId)
    }

    data class UploadResult(val success: Boolean, val fileId: String? = null, val needsReauth: Boolean = false, val quotaExceeded: Boolean = false)

    private data class RawResult(val success: Boolean, val httpCode: Int, val body: String?)

    private suspend fun executeWith401Retry(accessToken: String, build: (String) -> Request): Pair<Boolean, String?>? {
        val r = executeRequestWith401Retry(accessToken, acceptNoBody = false, build)
        return r.success to r.body
    }

    private suspend fun executeRequestWith401Retry(accessToken: String, acceptNoBody: Boolean, build: (String) -> Request): RawResult {
        fun runOnce(token: String): RawResult {
            httpClient.newCall(build(token)).execute().use { resp ->
                val code = resp.code
                val ok = resp.isSuccessful
                val body = if (acceptNoBody) null else runCatching { resp.body?.string() }.getOrNull()
                // Do not log body.
                return RawResult(ok, code, body)
            }
        }
        val first = runCatching { runOnce(accessToken) }.getOrElse { e ->
            Log.w(TAG, "http failed stage=request err=")
            return RawResult(false, -1, null)
        }
        if (first.httpCode != 401) return first

        // 401: cannot silently mint a different token without UI here; signal reauth.
        Log.w(TAG, "http unauthorized stage=request http=401")
        return RawResult(false, 401, null)
    }
}

