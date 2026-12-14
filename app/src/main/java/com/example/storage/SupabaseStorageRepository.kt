package com.example.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.BuildConfig
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class SupabaseStorageRepository(
    private val baseUrl: String = BuildConfig.SUPABASE_URL,
    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY,
    private val bucket: String = BuildConfig.SUPABASE_STORAGE_BUCKET,
    private val httpClient: OkHttpClient = defaultHttpClient
) {

    val isConfigured: Boolean
        get() = isValidConfiguration(baseUrl, anonKey, bucket)

    suspend fun uploadBytes(
        folder: String,
        fileName: String,
        bytes: ByteArray,
        contentType: String,
        upsert: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Supabase Storage is not configured yet. Add SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets."
                )
            )
        }
        if (bytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Cannot upload empty file."))
        }
        if (bytes.size > MAX_UPLOAD_BYTES) {
            return@withContext Result.failure(
                IllegalArgumentException("File exceeds maximum 5 MB upload size.")
            )
        }

        val cleanPath = normalizeObjectPath(folder, fileName)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid storage object path."))
        val endpoint = buildUploadEndpoint(baseUrl, bucket, cleanPath)
        val trimmedKey = anonKey.trim()

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(bytes.toRequestBody(contentType.toMediaType()))
            .header("apikey", trimmedKey)
            .header("x-upsert", if (upsert) "true" else "false")
        if (isLegacyJwtKey(trimmedKey)) {
            requestBuilder.header("Authorization", "Bearer $trimmedKey")
        }
        val request = requestBuilder.build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(parseSupabaseError(response.code, bodyText))
                    )
                }
                Result.success(buildPublicObjectUrl(baseUrl, bucket, cleanPath))
            }
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "Supabase upload failed: ${e.localizedMessage ?: "Check network and Supabase settings."}",
                    e
                )
            )
        }
    }

    suspend fun uploadImageUri(
        context: Context,
        imageUri: Uri,
        folder: String,
        fileBaseName: String
    ): Result<String> {
        val jpegBytes = withContext(Dispatchers.IO) {
            readAndCompressImage(context, imageUri)
        }.getOrElse { return Result.failure(it) }

        val safeBase = fileBaseName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(48).ifBlank { "photo" }
        return uploadBytes(
            folder = folder,
            fileName = "$safeBase.jpg",
            bytes = jpegBytes,
            contentType = "image/jpeg",
            upsert = true
        )
    }

    suspend fun uploadCsvReport(fileName: String, csvContent: String): Result<String> {
        val safeFile = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "safiri-report.csv" }
        return uploadBytes(
            folder = "reports",
            fileName = safeFile,
            bytes = csvContent.toByteArray(Charsets.UTF_8),
            contentType = "text/csv; charset=utf-8",
            upsert = true
        )
    }

    private fun readAndCompressImage(context: Context, uri: Uri): Result<ByteArray> {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalStateException("Could not open selected image."))

            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: return Result.failure(IllegalArgumentException("Selected file is not a valid image."))

            val scaled = scaleBitmapDown(decoded, MAX_IMAGE_DIMENSION_PX)
            val output = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, output)
            if (scaled !== decoded) {
                scaled.recycle()
            }
            decoded.recycle()
            Result.success(output.toByteArray())
        } catch (e: Exception) {
            Result.failure(e)
        }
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

    companion object {
        private const val MAX_UPLOAD_BYTES = 5 * 1024 * 1024
        private const val MAX_IMAGE_DIMENSION_PX = 1024

        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        fun isLegacyJwtKey(key: String): Boolean {
            val trimmed = key.trim()
            if (trimmed.startsWith("sb_publishable_", ignoreCase = true)) return false
            if (trimmed.startsWith("sb_secret_", ignoreCase = true)) return false
            val segments = trimmed.split(".")
            return segments.size == 3 && segments.all { it.isNotBlank() }
        }

        fun isValidConfiguration(baseUrl: String, anonKey: String, bucket: String): Boolean {
            val url = baseUrl.trim()
            val key = anonKey.trim()
            val cleanBucket = bucket.trim()
            if (url.isEmpty() || key.isEmpty() || cleanBucket.isEmpty()) return false
            if (!url.startsWith("https://", ignoreCase = true)) return false
            if (url.contains("YOUR_PROJECT_REF", ignoreCase = true)) return false
            if (key.contains("YOUR_SUPABASE_ANON_KEY", ignoreCase = true)) return false
            if (key.startsWith("sb_secret_", ignoreCase = true)) return false
            return true
        }

        fun normalizeObjectPath(folder: String, fileName: String): String? {
            val rawSegments = (folder.split("/") + fileName.split("/"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (rawSegments.isEmpty()) return null
            if (rawSegments.any { it == "." || it == ".." || it.contains("..") }) return null
            val sanitized = rawSegments.map { seg ->
                seg.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            }
            if (sanitized.any { it.isEmpty() }) return null
            return sanitized.joinToString("/")
        }

        fun buildUploadEndpoint(baseUrl: String, bucket: String, objectPath: String): String {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val cleanBucket = bucket.trim().trim('/')
            val cleanPath = objectPath.trim().trimStart('/')
            return "$cleanBase/storage/v1/object/$cleanBucket/$cleanPath"
        }

        fun buildPublicObjectUrl(baseUrl: String, bucket: String, objectPath: String): String {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val cleanBucket = bucket.trim().trim('/')
            val cleanPath = objectPath.trim().trimStart('/')
            return "$cleanBase/storage/v1/object/public/$cleanBucket/$cleanPath"
        }

        fun parseSupabaseError(statusCode: Int, body: String): String {
            val fromJson = runCatching {
                val json = JSONObject(body)
                (json.optString("message") ?: "").ifBlank { json.optString("error") ?: "" }
            }.getOrNull().orEmpty().trim()
            val parsedMessage = if (fromJson.isNotBlank()) {
                fromJson
            } else {
                val messageRegex = Regex(""""message"\s*:\s*"((?:[^"\\]|\\.)*)"""")
                val errorRegex = Regex(""""error"\s*:\s*"((?:[^"\\]|\\.)*)"""")
                (messageRegex.find(body)?.groupValues?.getOrNull(1)
                    ?: errorRegex.find(body)?.groupValues?.getOrNull(1))
                    ?.replace("\\\"", "\"")
                    ?.trim()
                    .orEmpty()
            }
            return if (parsedMessage.isNotBlank()) {
                "Supabase Storage error ($statusCode): $parsedMessage"
            } else {
                "Supabase Storage rejected the upload (HTTP $statusCode)."
            }
        }
    }
}
