package com.sixcy.randooom.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ChatMediaPreparer {
    private const val TAG = "ChatMediaPreparer"
    const val MAX_IMAGE_DIMENSION = 1600
    const val JPEG_QUALITY = 80
    const val MAX_VIDEO_BYTES: Long = 20L * 1024L * 1024L

    data class PreparedImage(val dataUri: String, val width: Int, val height: Int, val bytes: Int)
    data class PreparedVideo(val uriString: String, val bytes: Long)

    private fun openImageInputStream(context: Context, uri: Uri): java.io.InputStream? {
        runCatching { context.contentResolver.openInputStream(uri) }
            .getOrNull()
            ?.let { return it }
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
                    .also { pfd.close() }
            }
        }.getOrNull()?.let { return it.inputStream() }
        return uri.path?.let { path -> File(path).takeIf { it.isFile }?.inputStream() }
    }

    fun prepareImageFromUri(context: Context, uri: Uri): PreparedImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openImageInputStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IllegalStateException("Tidak bisa membaca foto")

        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) throw IllegalStateException("Format foto tidak valid")

        val sample = calculateInSampleSize(srcW, srcH, MAX_IMAGE_DIMENSION, MAX_IMAGE_DIMENSION)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openImageInputStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("Gagal memuat foto")

        val rotated = applyExifOrientation(context, uri, decoded)
        val scaled = scaleToMaxDimension(rotated, MAX_IMAGE_DIMENSION)
        if (scaled !== rotated) rotated.recycle()
        if (scaled !== decoded && rotated !== decoded) decoded.recycle()

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        val bytes = out.toByteArray()
        val width = scaled.width
        val height = scaled.height
        scaled.recycle()

        val dataUri = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        Log.i(TAG, "prepareImageFromUri src=${srcW}x${srcH} sample=$sample out=${width}x${height} bytes=${bytes.size}")
        return PreparedImage(dataUri = dataUri, width = width, height = height, bytes = bytes.size)
    }

    fun prepareVideoFromUri(context: Context, uri: Uri): PreparedVideo {
        val size = resolveSize(context, uri)
        if (size <= 0L) throw IllegalStateException("Video tidak valid atau kosong")
        if (size > MAX_VIDEO_BYTES) {
            val mb = String.format("%.1f", size / (1024.0 * 1024.0))
            throw IllegalStateException("Video terlalu besar (${mb}MB). Maksimal 20MB. Rekam lebih singkat atau pilih video yang lebih kecil.")
        }
        // Simpan ke filesDir agar URI picker mentah tidak dipakai ulang (izin bisa hilang).
        val stableUri = when (uri.scheme) {
            "file" -> {
                val path = uri.path
                val f = path?.let { File(it) }
                if (f != null && f.exists() && isInAppFilesDir(context, f)) uri else copyToInternalFiles(context, uri, "video_${System.currentTimeMillis()}.mp4")
            }
            "content" -> copyToInternalFiles(context, uri, "video_${System.currentTimeMillis()}.mp4")
            else -> uri
        }
        Log.i(TAG, "prepareVideoFromUri size=$size uri=$stableUri")
        return PreparedVideo(uriString = stableUri.toString(), bytes = size)
    }

    fun copyToCache(context: Context, uri: Uri, fileName: String): Uri {
        return copyToInternalFiles(context, uri, fileName)
    }

    fun copyToInternalFiles(context: Context, uri: Uri, fileName: String): Uri {
        // Hindari duplikasi jika sumber sudah file di dalam filesDir aplikasi.
        if (uri.scheme == "file") {
            val src = uri.path?.let { File(it) }
            if (src != null && src.exists() && isInAppFilesDir(context, src)) return uri
        }
        val dir = File(context.filesDir, "chat_media").apply { mkdirs() }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val outFile = File(dir, "${System.currentTimeMillis()}_$safeName")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output); output.flush() }
            } ?: throw IllegalStateException("Tidak bisa membaca media")
        } catch (se: SecurityException) {
            runCatching { if (outFile.exists()) outFile.delete() }
            throw IllegalStateException("Izin akses media tidak tersedia. Pilih media lagi.", se)
        } catch (io: java.io.IOException) {
            runCatching { if (outFile.exists()) outFile.delete() }
            throw io
        }
        return Uri.fromFile(outFile)
    }

    private fun isInAppFilesDir(context: Context, file: File): Boolean = runCatching {
        val root = context.filesDir.canonicalFile
        val target = file.canonicalFile
        target.path == root.path || target.path.startsWith(root.path + File.separator)
    }.getOrDefault(false)

    private fun resolveSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") return File(uri.path ?: return -1L).length()
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrElse {
            context.contentResolver.openInputStream(uri)?.use { input ->
                var total = 0L
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_VIDEO_BYTES + 1024L) return total // early exit
                }
                total
            } ?: -1L
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        var halfHeight = height / 2
        var halfWidth = width / 2
        while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
            inSampleSize *= 2
        }
        return max(1, inSampleSize)
    }

    private fun scaleToMaxDimension(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val largest = max(w, h)
        if (largest <= maxDim || largest <= 0) return src
        val ratio = maxDim.toFloat() / largest.toFloat()
        val nw = (w * ratio).roundToInt().coerceAtLeast(1)
        val nh = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.preScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.preScale(-1f, 1f) }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }.getOrElse { bitmap }
    }

    fun cleanupTemp(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, "media_prep")
            if (dir.exists()) {
                val now = System.currentTimeMillis()
                dir.listFiles()?.forEach { f -> if (now - f.lastModified() > 24 * 60 * 60 * 1000L) f.delete() }
            }
        }
    }
}
