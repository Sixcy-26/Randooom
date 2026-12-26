package com.sixcy.randooom.auth

import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.util.UUID

class FirebaseAuthManager(private val appContext: Context) {
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()

    fun currentUser(): FirebaseUser? = auth.currentUser

    fun isSignedIn(): Boolean = auth.currentUser != null

    suspend fun getIdToken(forceRefresh: Boolean = false): String? {
        val user = auth.currentUser ?: return null
        return runCatching { user.getIdToken(forceRefresh).await().token }.getOrNull()
    }

    suspend fun signInWithEmail(email: String, password: String): Result<FirebaseUser> = runCatching {
        auth.signInWithEmailAndPassword(email.trim(), password).await().user
            ?: error("Akun tidak ditemukan.")
    }

    suspend fun registerWithEmail(name: String, email: String, password: String): Result<FirebaseUser> = runCatching {
        val user = auth.createUserWithEmailAndPassword(email.trim(), password).await().user
            ?: error("Gagal membuat akun.")
        val cleanName = name.trim()
        if (cleanName.isNotBlank()) {
            val req = UserProfileChangeRequest.Builder().setDisplayName(cleanName).build()
            runCatching { user.updateProfile(req).await() }
        }
        user
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    suspend fun signInWithGoogle(activityContext: Context, webClientId: String): Result<FirebaseUser> = runCatching {
        val credentialManager = CredentialManager.create(activityContext)
        val nonce = generateNonce()
        val idToken = obtainGoogleIdToken(credentialManager, activityContext, webClientId, nonce)
        val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(firebaseCredential).await().user ?: error("Gagal masuk dengan Google.")
    }

    suspend fun signOut(activityContext: Context? = null) {
        runCatching { auth.signOut() }
        val ctx = activityContext ?: appContext
        runCatching { CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest()) }
    }

    private suspend fun obtainGoogleIdToken(
        credentialManager: CredentialManager,
        activityContext: Context,
        webClientId: String,
        nonce: String
    ): String {
        // 1) Coba akun Google yang sudah terotorisasi (lebih mulus untuk user returning).
        try {
            val authorizedOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .setNonce(nonce)
                .build()
            val request = GetCredentialRequest.Builder().addCredentialOption(authorizedOption).build()
            val result = credentialManager.getCredential(activityContext, request)
            Log.i(TAG, "Google sign-in: authorized account credential received")
            return extractGoogleIdToken(result)
        } catch (e: NoCredentialException) {
            Log.w(TAG, "Google sign-in: no authorized credential, retrying with any Google account. type=${e.javaClass.simpleName}")
        } catch (e: GetCredentialException) {
            // Error selain "no credential" (mis. provider issue) tetap dicoba fallback di bawah.
            Log.w(TAG, "Google sign-in: authorized-account step failed, will fallback. type=${e.javaClass.simpleName} message=${e.message}")
        }

        // 2) Coba semua akun Google di perangkat (user baru / install ulang / HP kedua).
        try {
            val anyAccountOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .setNonce(nonce)
                .build()
            val request = GetCredentialRequest.Builder().addCredentialOption(anyAccountOption).build()
            val result = credentialManager.getCredential(activityContext, request)
            Log.i(TAG, "Google sign-in: Google account picker credential received")
            return extractGoogleIdToken(result)
        } catch (e: NoCredentialException) {
            Log.w(TAG, "Google sign-in: no Google ID credential available, falling back to SignInWithGoogleOption. type=${e.javaClass.simpleName}")
        } catch (e: GetCredentialCancellationException) {
            throw e
        } catch (e: GetCredentialException) {
            Log.w(TAG, "Google sign-in: any-account step failed, falling back to SignInWithGoogleOption. type=${e.javaClass.simpleName} message=${e.message}")
        }

        // 3) Fallback terakhir: alur Sign-In Google eksplisit (lebih kompatibel untuk kasus "No credentials available").
        val signInOption = GetSignInWithGoogleOption.Builder(webClientId)
            .setNonce(nonce)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(signInOption).build()
        return try {
            val result = credentialManager.getCredential(activityContext, request)
            Log.i(TAG, "Google sign-in: SignInWithGoogleOption credential received")
            extractGoogleIdToken(result)
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Google sign-in failed. type=${e.javaClass.name} message=${e.message}", e)
            throw e
        }
    }

    private fun generateNonce(): String {
        val nonceBytes = UUID.randomUUID().toString().toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(nonceBytes)
            .joinToString("") { "%02x".format(it) }
    }

    private fun extractGoogleIdToken(result: GetCredentialResponse): String {
        val credential = result.credential
        if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return GoogleIdTokenCredential.createFrom(credential.data).idToken
        }
        // Fallback for some providers
        val data = credential.data
        val token = data.getString("com.google.android.libraries.identity.googleid.BUNDLE_KEY_ID_TOKEN")
        if (!token.isNullOrBlank()) return token
        throw IllegalStateException("Token Google tidak ditemukan.")
    }

    companion object {
        private const val TAG = "FirebaseAuthManager"
        // Web OAuth client ID (client_type 3) dari Firebase project randooom-41660.
        // Diperlukan untuk Google Sign-In via Credential Manager.
        const val DEFAULT_WEB_CLIENT_ID = "891415686028-a5bl22amsaio0qqvad0rc6mpie7sc6en.apps.googleusercontent.com"

        fun friendlyError(e: Throwable): String {
            val code = (e as? FirebaseAuthException)?.errorCode.orEmpty()
            return when (code) {
                "ERROR_INVALID_EMAIL" -> "Format email tidak valid."
                "ERROR_USER_NOT_FOUND" -> "Email belum terdaftar."
                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_INVALID_LOGIN_CREDENTIALS" -> "Email atau kata sandi salah."
                "ERROR_EMAIL_ALREADY_IN_USE" -> "Email ini sudah terdaftar. Silakan masuk."
                "ERROR_WEAK_PASSWORD" -> "Kata sandi terlalu lemah. Gunakan minimal 6 karakter."
                "ERROR_USER_DISABLED" -> "Akun ini dinonaktifkan."
                "ERROR_TOO_MANY_REQUESTS" -> "Terlalu banyak percobaan. Coba lagi beberapa saat lagi."
                "ERROR_NETWORK_REQUEST_FAILED" -> "Koneksi internet bermasalah. Coba lagi."
                "ERROR_OPERATION_NOT_ALLOWED" -> "Metode masuk ini belum diaktifkan."
                else -> {
                    val credType = e.javaClass.simpleName
                    val msg = e.message.orEmpty()
                    Log.w(TAG, "Auth error code=$code type=$credType msg=$msg")
                    when {
                        e is NoCredentialException -> "Akun Google tidak tersedia di perangkat ini. Pastikan akun Google sudah login dan Google Play Services aktif, lalu coba lagi."
                        e is GetCredentialCancellationException -> "Login dibatalkan."
                        e is GetCredentialException -> "Gagal membuka login Google ($credType). Pastikan Google Play Services aktif dan coba lagi."
                        msg.contains("network", true) -> "Koneksi internet bermasalah. Coba lagi."
                        msg.contains("canceled", true) || msg.contains("cancelled", true) -> "Login dibatalkan."
                        else -> msg.takeIf { it.isNotBlank() } ?: "Terjadi kesalahan. Coba lagi."
                    }
                }
            }
        }
    }
}
