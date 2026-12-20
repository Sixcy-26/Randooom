package com.sixcy.randooom.peer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AppUpdateChecker {
    private const val RELEASES_API = "https://api.github.com/repos/Sixcy-26/Randooom/releases/latest"
    private const val PREFS = "randooom_update_prefs"
    private const val KEY_LAST_NOTIFIED_VERSION = "last_notified_version"
    private const val KEY_LAST_CHECKED_AT = "last_checked_at"

    data class UpdateInfo(
        val hasUpdate: Boolean,
        val latestVersion: String,
        val releaseNotes: String,
        val downloadUrl: String
    )

    fun getCurrentVersionName(context: Context): String {
        return try {
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            pkg.versionName ?: "0.0.0"
        } catch (_: Exception) {
            "0.0.0"
        }
    }

    suspend fun checkForGitHubUpdate(currentVersion: String): UpdateInfo = withContext(Dispatchers.IO) {
        try {
            val url = URL(RELEASES_API)
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github.v3+json")
                connectTimeout = 7000
                readTimeout = 7000
            }
            connection.use { conn ->
                if (conn.responseCode == 200) {
                    val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(jsonStr)
                    val tagName = json.optString("tag_name", currentVersion).removePrefix("v").trim()
                    val body = json.optString("body", "Pembaruan versi baru tersedia.")
                    val assets = json.optJSONArray("assets")
                    var apkUrl = ""
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            val name = asset.optString("name", "")
                            if (name.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = asset.optString("browser_download_url", "")
                                break
                            }
                        }
                    }
                    if (apkUrl.isEmpty()) {
                        apkUrl = json.optString("html_url", "https://github.com/Sixcy-26/Randooom/releases")
                    }

                    val hasNewer = isVersionNewer(currentVersion, tagName)
                    UpdateInfo(hasNewer, tagName, body, apkUrl)
                } else {
                    UpdateInfo(false, currentVersion, "", "")
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            UpdateInfo(false, currentVersion, "", "")
        }
    }

    fun shouldNotify(context: Context, latestVersion: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LAST_NOTIFIED_VERSION, "") != latestVersion
    }

    fun markNotified(context: Context, latestVersion: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_NOTIFIED_VERSION, latestVersion)
            .apply()
    }

    fun shouldCheckNow(context: Context, minIntervalMs: Long): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_CHECKED_AT, 0L)
        return System.currentTimeMillis() - last >= minIntervalMs
    }

    fun markChecked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECKED_AT, System.currentTimeMillis())
            .apply()
    }

    private fun isVersionNewer(current: String, latest: String): Boolean {
        return try {
            val curParts = current.removePrefix("v").trim().split(".").map { it.toIntOrNull() ?: 0 }
            val latParts = latest.removePrefix("v").trim().split(".").map { it.toIntOrNull() ?: 0 }
            val size = maxOf(curParts.size, latParts.size)
            for (i in 0 until size) {
                val c = curParts.getOrNull(i) ?: 0
                val l = latParts.getOrNull(i) ?: 0
                if (l > c) return true
                if (l < c) return false
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T {
        return try {
            block(this)
        } finally {
            try { disconnect() } catch (_: Exception) {}
        }
    }
}
