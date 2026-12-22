package com.sixcy.randooom.peer

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

object MediaStorageHelper {

    private const val TAG = "MediaStorageHelper"

    /**
     * Auto-saves an image (Base64 data URI or raw bytes) to device MediaStore Pictures/Randooom.
     */
    fun saveImageToGallery(context: Context, imageContent: String, customFilename: String? = null): Uri? {
        return try {
            if (imageContent.isBlank()) return null
            val base64Str = if (imageContent.startsWith("data:image")) {
                imageContent.substringAfter(",")
            } else {
                imageContent
            }
            val bytes = Base64.decode(base64Str, Base64.DEFAULT)
            if (bytes.isEmpty()) return null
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
     * Auto-saves a video (Base64 data URI, content URI, or bytes) to device MediaStore Movies/Randooom.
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

            if (videoContent.startsWith("data:video")) {
                val base64Str = videoContent.substringAfter(",")
                val bytes = Base64.decode(base64Str, Base64.DEFAULT)
                resolver.openOutputStream(uri)?.use { it.write(bytes); it.flush() }
            } else if (videoContent.startsWith("content://") || videoContent.startsWith("file://")) {
                val srcUri = Uri.parse(videoContent)
                resolver.openInputStream(srcUri)?.use { input ->
                    resolver.openOutputStream(uri)?.use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
            } else {
                val bytes = Base64.decode(videoContent, Base64.DEFAULT)
                resolver.openOutputStream(uri)?.use { it.write(bytes); it.flush() }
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

    /**
     * Guarantees media is saved in internal app cache/media folder so it can be opened at any time inside the app.
     */
    fun getOrSaveLocalMediaUri(context: Context, msgId: String, type: String, content: String): Uri? {
        return try {
            val mediaDir = File(context.filesDir, "randooom_media").apply { if (!exists()) mkdirs() }
            val ext = if (type == "video") ".mp4" else ".jpg"
            val targetFile = File(mediaDir, "media_${msgId.take(12)}$ext")

            if (targetFile.exists() && targetFile.length() > 0) {
                return Uri.fromFile(targetFile)
            }

            if (content.startsWith("data:image") || content.startsWith("data:video")) {
                val base64Str = content.substringAfter(",")
                val bytes = Base64.decode(base64Str, Base64.DEFAULT)
                FileOutputStream(targetFile).use { it.write(bytes); it.flush() }
            } else if (content.startsWith("content://") || content.startsWith("file://")) {
                val srcUri = Uri.parse(content)
                context.contentResolver.openInputStream(srcUri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
            } else {
                val bytes = Base64.decode(content, Base64.DEFAULT)
                FileOutputStream(targetFile).use { it.write(bytes); it.flush() }
            }

            // Also trigger background copy to public MediaStore gallery for convenience
            if (type == "video") {
                saveVideoToGallery(context, content)
            } else {
                saveImageToGallery(context, content)
            }

            Uri.fromFile(targetFile)
        } catch (e: Exception) {
            Log.e(TAG, "Gagal getOrSaveLocalMediaUri: ${e.message}")
            runCatching {
                if (content.startsWith("content://") || content.startsWith("file://")) Uri.parse(content) else null
            }.getOrNull()
        }
    }
}
