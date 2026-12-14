package com.example

import com.example.storage.SupabaseStorageRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseStorageRepositoryTest {

    @Test
    fun `isValidConfiguration rejects blanks, placeholders, and cleartext http`() {
        assertFalse(SupabaseStorageRepository.isValidConfiguration("", "key", "safiri-storage"))
        assertFalse(SupabaseStorageRepository.isValidConfiguration("https://YOUR_PROJECT_REF.supabase.co", "key", "safiri-storage"))
        assertFalse(SupabaseStorageRepository.isValidConfiguration("https://abc.supabase.co", "YOUR_SUPABASE_ANON_KEY", "safiri-storage"))
        assertFalse(SupabaseStorageRepository.isValidConfiguration("http://abc.supabase.co", "anon_123", "safiri-storage"))
        assertFalse(SupabaseStorageRepository.isValidConfiguration("https://abc.supabase.co", "anon_123", ""))
        assertFalse(SupabaseStorageRepository.isValidConfiguration("https://abc.supabase.co", "sb_secret_abc123", "safiri-storage"))
        assertTrue(SupabaseStorageRepository.isValidConfiguration("https://abc.supabase.co", "sb_publishable_demo_key", "safiri-storage"))
        assertTrue(SupabaseStorageRepository.isValidConfiguration("https://abc.supabase.co", "anon_123", "safiri-storage"))
    }

    @Test
    fun `normalizeObjectPath prevents traversal and builds canonical storage URLs`() {
        assertNull(SupabaseStorageRepository.normalizeObjectPath("../secret", "photo.jpg"))
        assertNull(SupabaseStorageRepository.normalizeObjectPath("students", "../../etc/passwd"))
        assertNull(SupabaseStorageRepository.normalizeObjectPath("", ""))

        val path = SupabaseStorageRepository.normalizeObjectPath("students", "st 123.jpg")
        assertEquals("students/st_123.jpg", path)
        assertEquals(
            "https://proj.supabase.co/storage/v1/object/safiri-storage/students/st_123.jpg",
            SupabaseStorageRepository.buildUploadEndpoint("https://proj.supabase.co/", "safiri-storage", path!!)
        )
        assertEquals(
            "https://proj.supabase.co/storage/v1/object/public/safiri-storage/students/st_123.jpg",
            SupabaseStorageRepository.buildPublicObjectUrl("https://proj.supabase.co/", "safiri-storage", path)
        )
    }

    @Test
    fun `parseSupabaseError extracts server JSON message cleanly`() {
        val msg = SupabaseStorageRepository.parseSupabaseError(
            403,
            """{"statusCode":"403","error":"Unauthorized","message":"new row violates row-level security policy"}"""
        )
        assertTrue(msg.contains("403"))
        assertTrue(msg.contains("row-level security policy"))
    }

    @Test
    fun `uploadCsvReport sends expected Supabase headers for legacy JWT key`() = runBlocking {
        var capturedUrl = ""
        var capturedMethod = ""
        var capturedApiKey = ""
        var capturedAuth = ""
        var capturedUpsert = ""

        val mockClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedMethod = req.method
                capturedApiKey = req.header("apikey").orEmpty()
                capturedAuth = req.header("Authorization").orEmpty()
                capturedUpsert = req.header("x-upsert").orEmpty()

                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"Key":"safiri-storage/reports/safiri-report.csv"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = SupabaseStorageRepository(
            baseUrl = "https://demo-proj.supabase.co",
            anonKey = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJyb2xlIjoiYW5vbiJ9.sig",
            bucket = "safiri-storage",
            httpClient = mockClient
        )

        val result = repo.uploadCsvReport("safiri-transit-2026-12.csv", "Student,Status\nBrian,PAID\n")
        assertTrue(result.isSuccess)
        assertEquals("POST", capturedMethod)
        assertEquals(
            "https://demo-proj.supabase.co/storage/v1/object/safiri-storage/reports/safiri-transit-2026-12.csv",
            capturedUrl
        )
        assertEquals("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJyb2xlIjoiYW5vbiJ9.sig", capturedApiKey)
        assertEquals("Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJyb2xlIjoiYW5vbiJ9.sig", capturedAuth)
        assertEquals("true", capturedUpsert)
        assertEquals(
            "https://demo-proj.supabase.co/storage/v1/object/public/safiri-storage/reports/safiri-transit-2026-12.csv",
            result.getOrNull()
        )
    }

    @Test
    fun `uploadCsvReport omits Authorization Bearer header for sb_publishable key`() = runBlocking {
        var capturedApiKey = ""
        var capturedAuth: String? = "UNSET"

        val mockClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedApiKey = req.header("apikey").orEmpty()
                capturedAuth = req.header("Authorization")

                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"Key":"safiri-storage/reports/safiri-report.csv"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = SupabaseStorageRepository(
            baseUrl = "https://demo-proj.supabase.co",
            anonKey = "sb_publishable_demo12345",
            bucket = "safiri-storage",
            httpClient = mockClient
        )

        val result = repo.uploadCsvReport("safiri-transit-2026-12.csv", "Student,Status\nBrian,PAID\n")
        assertTrue(result.isSuccess)
        assertEquals("sb_publishable_demo12345", capturedApiKey)
        assertNull(capturedAuth)
    }

    @Test
    fun `uploadBytes fails cleanly when secrets are missing`() = runBlocking {
        val repo = SupabaseStorageRepository(
            baseUrl = "",
            anonKey = "",
            bucket = "safiri-storage"
        )
        assertFalse(repo.isConfigured)
        val result = repo.uploadCsvReport("test.csv", "a,b\n1,2\n")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("AI Studio Secrets"))
    }
}
