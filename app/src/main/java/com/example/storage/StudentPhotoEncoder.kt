package com.example.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object StudentPhotoEncoder {
    private const val MAX_THUMBNAIL_EDGE_PX = 320
    private const val MAX_BASE64_LENGTH = 150_000
    const val DATA_URI_PREFIX = "data:image/jpeg;base64,"

    suspend fun encodeThumbnailDataUri(context: Context, imageUri: Uri): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val rawBytes = context.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalStateException("Could not open selected image."))
                encodeRawImageBytesToDataUri(rawBytes)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun encodeRawImageBytesToDataUri(rawBytes: ByteArray): Result<String> {
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return Result.failure(IllegalArgumentException("Selected file is not a valid image."))
        return try {
            val scaled = scaleBitmapDown(decoded, MAX_THUMBNAIL_EDGE_PX)
            try {
                var quality = 78
                var encodedDataUri = ""
                while (quality >= 40) {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    val candidate = "$DATA_URI_PREFIX$b64"
                    encodedDataUri = candidate
                    if (candidate.length <= MAX_BASE64_LENGTH) {
                        return Result.success(candidate)
                    }
                    quality -= 12
                }
                if (encodedDataUri.length <= MAX_BASE64_LENGTH) {
                    Result.success(encodedDataUri)
                } else {
                    Result.failure(IllegalArgumentException("Selected image is too large for thumbnail storage."))
                }
            } finally {
                if (scaled !== decoded) {
                    scaled.recycle()
                }
            }
        } finally {
            decoded.recycle()
        }
    }

    fun decodeDataUriBytes(photoUrl: String?): ByteArray? {
        if (photoUrl.isNullOrBlank() || !photoUrl.startsWith(DATA_URI_PREFIX)) return null
        val payload = photoUrl.removePrefix(DATA_URI_PREFIX)
        if (payload.isBlank()) return null
        return runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
    }

    fun isValidFirestorePhotoValue(photoUrl: String?): Boolean {
        val trimmed = photoUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("https://", ignoreCase = true) && trimmed.length <= 1024) return true
        return trimmed.startsWith(DATA_URI_PREFIX) && trimmed.length <= 160_000
    }

    private fun scaleBitmapDown(source: Bitmap, maxEdge: Int): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= maxEdge && height <= maxEdge) return source
        val ratio = width.toFloat() / height.toFloat()
        val targetW: Int
        val targetH: Int
        if (width >= height) {
            targetW = maxEdge
            targetH = (maxEdge / ratio).toInt().coerceAtLeast(1)
        } else {
            targetH = maxEdge
            targetW = (maxEdge * ratio).toInt().coerceAtLeast(1)
        }
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }
}
