package com.sixcy.randooom.peer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CompressedProfilePhoto(
    val base64: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Int,
    val quality: Int
)

object ProfilePhotoHelper {

    private const val MAX_SOURCE_DIMENSION = 1440
    private const val PRIMARY_OUTPUT_SIZE = 320
    private const val FALLBACK_OUTPUT_SIZE = 256
    private const val TARGET_MAX_RAW_BYTES = 36 * 1024 // ~48 KB Base64, optimal for Nostr Kind 0 metadata payload
    private const val HARD_MAX_RAW_BYTES = 54 * 1024   // ~72 KB Base64

    // Cache decoded avatars so LazyColumn scrolling stays smooth without re-decoding
    private val avatarCache = object : LruCache<Int, ImageBitmap>(40) {}

    fun decodeOrientedBitmap(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.isEmpty()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // Fallback for formats BitmapFactory can't decode (e.g. some HEICs)
            return decodeWithImageDecoder(context, uri)
        }

        var sampleSize = 1
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        while (maxSide / (sampleSize * 2) >= MAX_SOURCE_DIMENSION) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
            ?: return decodeWithImageDecoder(context, uri)

        val orientation = try {
            ExifInterface(bytes.inputStream()).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        return applyExifOrientation(rawBitmap, orientation)
    }

    private fun decodeWithImageDecoder(context: Context, uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
                android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val maxSide = max(info.size.width, info.size.height)
                    if (maxSide > MAX_SOURCE_DIMENSION) {
                        val scale = MAX_SOURCE_DIMENSION.toFloat() / maxSide.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }.copy(Bitmap.Config.ARGB_8888, true)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
            }
            rotated
        } catch (_: OutOfMemoryError) {
            bitmap
        }
    }

    /**
     * Crops a normalized 1:1 region from [source], downscales with multi-step filtering
     * to preserve sharpness, and compresses adaptively to WebP for minimal database size.
     */
    fun cropSquareAndCompress(
        source: Bitmap,
        cropLeftPx: Int,
        cropTopPx: Int,
        cropSidePx: Int
    ): CompressedProfilePhoto {
        val maxSide = min(source.width, source.height)
        val safeSide = cropSidePx.coerceIn(1, maxSide)
        val safeLeft = cropLeftPx.coerceIn(0, (source.width - safeSide).coerceAtLeast(0))
        val safeTop = cropTopPx.coerceIn(0, (source.height - safeSide).coerceAtLeast(0))

        val squareCrop = Bitmap.createBitmap(source, safeLeft, safeTop, safeSide, safeSide)

        val candidates = listOf(
            PRIMARY_OUTPUT_SIZE to listOf(82, 76, 70, 64, 58),
            FALLBACK_OUTPUT_SIZE to listOf(80, 74, 68, 60, 52)
        )

        var bestBytes: ByteArray? = null
        var bestSize = FALLBACK_OUTPUT_SIZE
        var bestQuality = 60

        try {
            for ((targetSize, qualities) in candidates) {
                val scaled = stepDownScale(squareCrop, targetSize)
                try {
                    for (q in qualities) {
                        val bytes = encodeWebp(scaled, q)
                        bestBytes = bytes
                        bestSize = targetSize
                        bestQuality = q
                        if (bytes.size <= TARGET_MAX_RAW_BYTES) {
                            return CompressedProfilePhoto(
                                base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                                width = targetSize,
                                height = targetSize,
                                sizeBytes = bytes.size,
                                quality = q
                            )
                        }
                    }
                    // Accept slightly higher size at primary resolution if still comfortably under hard limit
                    if (targetSize == PRIMARY_OUTPUT_SIZE && bestBytes != null && bestBytes.size <= HARD_MAX_RAW_BYTES) {
                        return CompressedProfilePhoto(
                            base64 = Base64.encodeToString(bestBytes, Base64.NO_WRAP),
                            width = bestSize,
                            height = bestSize,
                            sizeBytes = bestBytes.size,
                            quality = bestQuality
                        )
                    }
                } finally {
                    if (scaled !== squareCrop) {
                        scaled.recycle()
                    }
                }
            }
        } finally {
            if (squareCrop !== source) {
                squareCrop.recycle()
            }
        }

        val finalBytes = bestBytes ?: ByteArray(0)
        return CompressedProfilePhoto(
            base64 = Base64.encodeToString(finalBytes, Base64.NO_WRAP),
            width = bestSize,
            height = bestSize,
            sizeBytes = finalBytes.size,
            quality = bestQuality
        )
    }

    /**
     * Multi-step halving downscale prevents aliasing/pixelation when shrinking large photos.
     */
    private fun stepDownScale(src: Bitmap, targetSize: Int): Bitmap {
        var current = src
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        while (current.width / 2 >= targetSize) {
            val nextSize = (current.width / 2f).roundToInt().coerceAtLeast(targetSize)
            val next = Bitmap.createBitmap(nextSize, nextSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(next)
            val matrix = Matrix().apply {
                val s = nextSize.toFloat() / current.width.toFloat()
                setScale(s, s)
            }
            canvas.drawBitmap(current, matrix, paint)
            if (current !== src) {
                current.recycle()
            }
            current = next
        }

        if (current.width == targetSize && current.height == targetSize) {
            return current
        }

        val finalBmp = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(finalBmp)
        val matrix = Matrix().apply {
            setScale(
                targetSize.toFloat() / current.width.toFloat(),
                targetSize.toFloat() / current.height.toFloat()
            )
        }
        canvas.drawBitmap(current, matrix, paint)
        if (current !== src) {
            current.recycle()
        }
        return finalBmp
    }

    @Suppress("DEPRECATION")
    private fun encodeWebp(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(format, quality, out)
        return out.toByteArray()
    }

    fun decodeBase64Avatar(photoBase64: String?): ImageBitmap? {
        if (photoBase64.isNullOrBlank()) return null
        val cacheKey = photoBase64.hashCode()
        avatarCache.get(cacheKey)?.let { return it }

        return try {
            val clean = photoBase64.substringAfter("base64,", photoBase64)
            val bytes = Base64.decode(clean, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val imageBitmap = bmp.asImageBitmap()
            avatarCache.put(cacheKey, imageBitmap)
            imageBitmap
        } catch (_: Exception) {
            null
        }
    }

    fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int = 400): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            val maxSide = max(bounds.outWidth, bounds.outHeight)
            while (maxSide / (sampleSize * 2) >= maxDim) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
        } catch (e: Exception) {
            null
        }
    }
}
