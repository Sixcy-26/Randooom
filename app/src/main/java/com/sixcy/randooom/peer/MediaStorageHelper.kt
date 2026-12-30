package com.sixcy.randooom.peer

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

object MediaStorageHelper {

    private const val TAG = "MediaStorageHelper"
    private const val PREFS = "randooom_prefs"
    private const val INDEX_KEY = "media_cache_index_json"

    data class MediaState(
        val status: String = "PENDING", // PENDING, DOWNLOADING, COMPLETED, FAILED
        val localPath: String? = null,
        val thumbPath: String? = null,
        val mimeType: String? = null,
        val durationMs: Long = 0L,
        val fileSize: Long = 0L,
        val error: String? = null
    )

    private val mem = ConcurrentHashMap<String, MediaState>()

    private fun indexPrefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadIndex(context: Context): JSONObject {
        val raw = indexPrefs(context).getString(INDEX_KEY, null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    private fun saveIndex(context: Context, obj: JSONObject) {
        runCatching { indexPrefs(context).edit().putString(INDEX_KEY, obj.toString()).apply() }
    }

    private fun key(msgId: String, type: String) = "${type.trim().lowercase()}:${msgId.trim()}"

    fun getState(context: Context, msgId: String, type: String): MediaState {
        val k = key(msgId, type)
        mem[k]?.let { return it }
        val obj = loadIndex(context).optJSONObject(k) ?: return MediaState()
        val st = MediaState(
            status = obj.optString("status", "PENDING"),
            localPath = obj.optString("localPath").takeIf { it.isNotBlank() },
            thumbPath = obj.optString("thumbPath").takeIf { it.isNotBlank() },
            mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() },
            durationMs = obj.optLong("durationMs", 0L),
            fileSize = obj.optLong("fileSize", 0L),
            error = obj.optString("error").takeIf { it.isNotBlank() }
        )
        mem[k] = st
        return st
    }

    private fun putState(context: Context, msgId: String, type: String, state: MediaState) {
        val k = key(msgId, type)
        mem[k] = state
        val root = loadIndex(context)
        root.put(k, JSONObject().apply {
            put("status", state.status)
            put("localPath", state.localPath ?: "")
            put("thumbPath", state.thumbPath ?: "")
            put("mimeType", state.mimeType ?: "")
            put("durationMs", state.durationMs)
            put("fileSize", state.fileSize)
            put("error", state.error ?: "")
        })
        saveIndex(context, root)
    }

    private fun mediaDir(context: Context, type: String): File {
        val dir = File(context.filesDir, if (type == "video") "media/videos" else "media/images")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun thumbDir(context: Context): File {
        val dir = File(context.filesDir, "media/thumbs")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun extFor(type: String, content: String): String {
        if (type == "video") {
            return when {
                content.contains("video/webm", true) -> ".webm"
                content.contains("video/quicktime", true) -> ".mov"
                content.contains("video/x-matroska", true) || content.contains(".mkv", true) -> ".mkv"
                else -> ".mp4"
            }
        }
        return when {
            content.contains("image/png", true) -> ".png"
            content.contains("image/webp", true) -> ".webp"
            content.contains("image/gif", true) -> ".gif"
            else -> ".jpg"
        }
    }

    private fun mimeFor(type: String, file: File): String {
        if (type != "video") {
            return when (file.extension.lowercase()) {
                "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/jpeg"
            }
        }
        return when (file.extension.lowercase()) {
            "webm" -> "video/webm"; "mov" -> "video/quicktime"; "mkv" -> "video/x-matroska"; else -> "video/mp4"
        }
    }

    private fun sanitizeId(msgId: String): String = msgId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64).ifBlank { "media_${System.currentTimeMillis()}" }

    fun getLocalFile(context: Context, msgId: String, type: String, content: String? = null): File? {
        val st = getState(context, msgId, type)
        val p = st.localPath
        if (!p.isNullOrBlank()) {
            val f = File(p)
            if (f.exists() && f.length() > 0) return f
        }
        val dir = mediaDir(context, type)
        val base = sanitizeId(msgId)
        dir.listFiles()?.firstOrNull { it.nameWithoutExtension == "media_$base" && it.length() > 0 }?.let { return it }
        // legacy location
        val legacy = File(File(context.filesDir, "randooom_media"), "media_${msgId.take(12)}${if (type == "video") ".mp4" else ".jpg"}")
        if (legacy.exists() && legacy.length() > 0) return legacy
        return null
    }

    fun getOrSaveLocalMediaUri(context: Context, msgId: String, type: String, content: String): Uri? {
        return runCatching {
            val file = ensureLocalMediaFile(context, msgId, type, content) ?: return@runCatching null
            Uri.fromFile(file)
        }.onFailure {
            Log.e(TAG, "[MEDIA_FLOW] getOrSaveLocalMediaUri failed msg=${msgId.take(12)} type=$type err=${it.message}")
        }.getOrNull()
    }

    fun ensureLocalMediaFile(context: Context, msgId: String, type: String, content: String): File? {
        val existing = getLocalFile(context, msgId, type, content)
        if (existing != null && existing.length() > 0) {
            val st = getState(context, msgId, type)
            if (st.status != "COMPLETED" || st.localPath != existing.absolutePath) {
                val thumb = if (type == "video") ensureVideoThumb(context, msgId, existing) else null
                putState(context, msgId, type, st.copy(status = "COMPLETED", localPath = existing.absolutePath, thumbPath = thumb?.first?.absolutePath ?: st.thumbPath, durationMs = if (type=="video") (thumb?.second ?: st.durationMs) else st.durationMs, fileSize = existing.length(), mimeType = mimeFor(type, existing), error = null))
            }
            if (type == "video") ensureVideoThumb(context, msgId, existing)
            Log.i(TAG, "[MEDIA_FLOW] local-hit msg=${msgId.take(12)} type=$type path=${existing.absolutePath} bytes=${existing.length()}")
            return existing
        }

        if (content.isBlank()) {
            putState(context, msgId, type, getState(context, msgId, type).copy(status = "FAILED", error = "Konten media kosong"))
            return null
        }

        putState(context, msgId, type, getState(context, msgId, type).copy(status = "DOWNLOADING", error = null))
        Log.i(TAG, "[MEDIA_FLOW] STARTED msg=${msgId.take(12)} type=$type source=${sourceKind(content)}")
        return try {
            val dir = mediaDir(context, type)
            val target = File(dir, "media_${sanitizeId(msgId)}${extFor(type, content)}")
            val tmp = File(dir, "media_${sanitizeId(msgId)}.tmp")
            writeContentToFile(context, content, tmp)
            if (!tmp.exists() || tmp.length() <= 0L) throw IllegalStateException("File hasil download kosong")
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            var durationMs = 0L
            var thumbPath: String? = null
            if (type == "video") {
                val thumb = ensureVideoThumb(context, msgId, target)
                thumbPath = thumb?.first?.absolutePath
                durationMs = thumb?.second ?: 0L
            }
            putState(context, msgId, type, MediaState(status = "COMPLETED", localPath = target.absolutePath, thumbPath = thumbPath, mimeType = mimeFor(type, target), durationMs = durationMs, fileSize = target.length(), error = null))
            Log.i(TAG, "[MEDIA_FLOW] COMPLETED msg=${msgId.take(12)} type=$type bytes=${target.length()} path=${target.absolutePath} thumb=$thumbPath durMs=$durationMs")
            // best-effort copy to public gallery (non-fatal)
            runCatching { if (type == "video") saveVideoToGallery(context, "file://${target.absolutePath}") else saveImageToGallery(context, encodeFileToDataUri(target, mimeFor(type, target))) }
            target
        } catch (e: Exception) {
            Log.w(TAG, "[MEDIA_FLOW] FAILED msg=${msgId.take(12)} type=$type err=${e.message}")
            putState(context, msgId, type, getState(context, msgId, type).copy(status = "FAILED", error = e.message ?: "Gagal memproses media"))
            null
        }
    }

    private fun sourceKind(content: String): String = when {
        content.startsWith("data:") -> "data-uri"
        content.startsWith("content://") -> "content-uri"
        content.startsWith("file://") -> "file-uri"
        content.startsWith("http://") || content.startsWith("https://") -> "http-url"
        else -> "base64/raw"
    }

    private fun writeContentToFile(context: Context, content: String, outFile: File) {
        when {
            content.startsWith("data:") -> {
                val base64Str = content.substringAfter(",")
                val bytes = Base64.decode(base64Str, Base64.DEFAULT)
                FileOutputStream(outFile).use { it.write(bytes); it.flush() }
            }
            content.startsWith("content://") || content.startsWith("file://") -> {
                val srcUri = Uri.parse(content)
                try {
                    context.contentResolver.openInputStream(srcUri)?.use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output); output.flush() }
                    } ?: throw IllegalStateException("Tidak bisa membuka sumber media")
                } catch (se: SecurityException) {
                    throw IllegalStateException("Izin akses media sudah tidak berlaku. Buka ulang media dari sumbernya.", se)
                }
            }
            content.startsWith("http://") || content.startsWith("https://") -> {
                downloadHttpToFile(content, outFile)
            }
            else -> {
                val bytes = Base64.decode(content, Base64.DEFAULT)
                FileOutputStream(outFile).use { it.write(bytes); it.flush() }
            }
        }
    }

    private fun downloadHttpToFile(urlStr: String, outFile: File) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("Accept", "*/*")
            }
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            conn.inputStream.use { input -> FileOutputStream(outFile).use { output -> input.copyTo(output); output.flush() } }
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun encodeFileToDataUri(file: File, mime: String): String {
        val bytes = file.readBytes()
        return "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun ensureVideoThumb(context: Context, msgId: String, videoFile: File): Pair<File, Long>? {
        val existingThumb = getState(context, msgId, "video").thumbPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0 }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val frameUs = if (durationMs >= 1000L) 1_000_000L else 0L
            val bmp = retriever.getFrameAtTime(frameUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (bmp != null) {
                val scaled = scaleBitmap(bmp, 640)
                val thumbFile = existingThumb ?: File(thumbDir(context), "thumb_${sanitizeId(msgId)}.jpg")
                val tmp = File(thumbDir(context), "thumb_${sanitizeId(msgId)}.tmp")
                FileOutputStream(tmp).use { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it); it.flush() }
                if (thumbFile.exists()) thumbFile.delete()
                if (!tmp.renameTo(thumbFile)) { tmp.copyTo(thumbFile, overwrite = true); tmp.delete() }
                if (scaled !== bmp) scaled.recycle()
                bmp.recycle()
                val st = getState(context, msgId, "video")
                putState(context, msgId, "video", st.copy(thumbPath = thumbFile.absolutePath, durationMs = durationMs, localPath = st.localPath ?: videoFile.absolutePath, status = if (st.status == "PENDING") "COMPLETED" else st.status, fileSize = videoFile.length(), mimeType = st.mimeType ?: "video/mp4"))
                Log.i(TAG, "[MEDIA_FLOW] THUMB msg=${msgId.take(12)} thumb=${thumbFile.absolutePath} durMs=$durationMs")
                Pair(thumbFile, durationMs)
            } else {
                Log.w(TAG, "[MEDIA_FLOW] THUMB_FAIL msg=${msgId.take(12)} reason=no_frame")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "[MEDIA_FLOW] THUMB_FAIL msg=${msgId.take(12)} err=${e.message}")
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleBitmap(src: Bitmap, maxSide: Int): Bitmap {
        val w = src.width; val h = src.height
        val maxDim = maxOf(w, h)
        if (maxDim <= maxSide || maxDim <= 0) return src
        val ratio = maxSide.toFloat() / maxDim.toFloat()
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    fun getPlayableUri(context: Context, msgId: String, type: String, content: String): Uri? {
        val file = ensureLocalMediaFile(context, msgId, type, content) ?: return null
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrElse {
            Uri.fromFile(file)
        }
    }

    fun getFileProviderUri(context: Context, file: File): Uri {
        return runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file) }
            .getOrElse { Uri.fromFile(file) }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60
        val s = totalSec % 60
        return "%d:%02d".format(m, s)
    }

    /**
     * Auto-saves an image (Base64 data URI or raw bytes) to device MediaStore Pictures/Randooom.
     */
    fun saveImageToGallery(context: Context, imageContent: String, customFilename: String? = null): Uri? {
        return try {
            if (imageContent.isBlank()) return null
            val bytes = decodeToBytes(context, imageContent) ?: return null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null

            val filename = customFilename ?: "Randooom_IMG_${System.currentTimeMillis()}.jpg"
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Randooom")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menyimpan foto ke galeri: ${e.message}")
            null
        }
    }

    /**
     * Auto-saves a video to device MediaStore Movies/Randooom.
     */
    fun saveVideoToGallery(context: Context, videoContent: String, customFilename: String? = null): Uri? {
        return try {
            if (videoContent.isBlank()) return null
            val filename = customFilename ?: "Randooom_VID_${System.currentTimeMillis()}.mp4"
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, filename)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Randooom")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }

            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { output ->
                writeContentToStream(context, videoContent, output)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menyimpan video ke galeri: ${e.message}")
            null
        }
    }

    private fun decodeToBytes(context: Context, content: String): ByteArray? {
        return when {
            content.startsWith("data:") -> Base64.decode(content.substringAfter(","), Base64.DEFAULT)
            content.startsWith("content://") || content.startsWith("file://") -> {
                try {
                    context.contentResolver.openInputStream(Uri.parse(content))?.use { it.readBytes() }
                } catch (_: SecurityException) {
                    Log.w(TAG, "[MEDIA_FLOW] permission denied reading content uri")
                    null
                }
            }
            content.startsWith("http://") || content.startsWith("https://") -> {
                val tmp = File.createTempFile("dl", ".bin", context.cacheDir)
                try { downloadHttpToFile(content, tmp); tmp.readBytes() } finally { tmp.delete() }
            }
            else -> Base64.decode(content, Base64.DEFAULT)
        }
    }

    private fun writeContentToStream(context: Context, content: String, output: java.io.OutputStream) {
        when {
            content.startsWith("data:") -> {
                val bytes = Base64.decode(content.substringAfter(","), Base64.DEFAULT)
                output.write(bytes); output.flush()
            }
            content.startsWith("content://") || content.startsWith("file://") -> {
                try {
                    context.contentResolver.openInputStream(Uri.parse(content))?.use { input -> input.copyTo(output); output.flush() }
                        ?: throw IllegalStateException("Tidak bisa membuka sumber media")
                } catch (se: SecurityException) {
                    throw IllegalStateException("Izin akses media sudah tidak berlaku. Buka ulang media dari sumbernya.", se)
                }
            }
            content.startsWith("http://") || content.startsWith("https://") -> {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(content).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true; connectTimeout = 15000; readTimeout = 30000
                        setRequestProperty("Accept", "*/*")
                    }
                    conn.connect()
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    conn.inputStream.use { it.copyTo(output); output.flush() }
                } finally { runCatching { conn?.disconnect() } }
            }
            else -> {
                val bytes = Base64.decode(content, Base64.DEFAULT)
                output.write(bytes); output.flush()
            }
        }
        }

    fun clearDecryptedTempForAccount(context: Context, accountPubkey: String) {
        val clean = accountPubkey.trim().lowercase()
        if (clean.isBlank()) return
        val dirs = listOf(
            File(context.cacheDir, "media_dec_tmp_" + clean),
            File(context.filesDir, "media_dec_tmp_" + clean)
        )
        dirs.forEach { dir -> runCatching { if (dir.exists()) dir.deleteRecursively() } }
    }

    fun decryptedTempDir(context: Context, accountPubkey: String): File {
        val clean = accountPubkey.trim().lowercase().ifBlank { "anon" }
        return File(context.cacheDir, "media_dec_tmp_" + clean).apply { if (!exists()) mkdirs() }
    }
}

