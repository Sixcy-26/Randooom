package com.sixcy.randooom.peer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AppUpdateChecker {
    data class UpdateInfo(
        val hasUpdate: Boolean,
        val latestVersion: String,
        val releaseNotes: String,
        val downloadUrl: String
    )

    suspend fun checkForGitHubUpdate(currentVersion: String = "2.0.1"): UpdateInfo = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.github.com/repos/Sixcy-26/Randooom/releases/latest")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github.v3+json")
                connectTimeout = 5000
                readTimeout = 5000
            }
            if (connection.responseCode == 200) {
                val jsonStr = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(jsonStr)
                val tagName = json.optString("tag_name", "v2.0.1").removePrefix("v")
                val body = json.optString("body", "Pembaruan versi baru tersedia.")
                val assets = json.optJSONArray("assets")
                var apkUrl = ""
                if (assets != null && assets.length() > 0) {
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
        } catch (e: Exception) {
            e.printStackTrace()
            UpdateInfo(false, currentVersion, "", "")
        }
    }

    private fun isVersionNewer(current: String, latest: String): Boolean {
        try {
            val curParts = current.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
            val latParts = latest.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(curParts.size, latParts.size)) {
                val c = curParts.getOrNull(i) ?: 0
                val l = latParts.getOrNull(i) ?: 0
                if (l > c) return true
                if (l < c) return false
            }
        } catch (_: Exception) {}
        return false
    }
}
