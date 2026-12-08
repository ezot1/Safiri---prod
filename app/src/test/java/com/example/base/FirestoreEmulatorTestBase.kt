package com.example.base

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
abstract class FirestoreEmulatorTestBase {

    protected lateinit var firestore: FirebaseFirestore
    protected lateinit var auth: FirebaseAuth
    protected lateinit var databaseId: String

    @Before
    open fun setUpFirebase() {
        assumeTrue(
            "Firebase Auth/Firestore Emulators not running on $EMULATOR_HOST:$FIRESTORE_PORT/$AUTH_PORT",
            isPortOpen(EMULATOR_HOST, FIRESTORE_PORT) && isPortOpen(EMULATOR_HOST, AUTH_PORT)
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val resId = context.resources.getIdentifier("firestore_database_id", "string", context.packageName)
        databaseId = if (resId != 0) {
            context.getString(resId)
        } else {
            "ai-studio-android-safiri-50dfd15d-a4b4-46df-a41c-15b322f89f7e"
        }

        val app = if (FirebaseApp.getApps(context).isEmpty()) {
            val newApp = FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("com.aistudio.safiri.axrtqp")
                    .setProjectId(PROJECT_ID)
                    .setApiKey("fake-api-key-for-emulator")
                    .build()
            )
            val newFirestore = FirebaseFirestore.getInstance(newApp, databaseId)
            newFirestore.useEmulator(EMULATOR_HOST, FIRESTORE_PORT)
            newFirestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()

            val newAuth = FirebaseAuth.getInstance(newApp)
            newAuth.useEmulator(EMULATOR_HOST, AUTH_PORT)
            newApp
        } else {
            FirebaseApp.getInstance()
        }

        firestore = FirebaseFirestore.getInstance(app, databaseId)
        auth = FirebaseAuth.getInstance(app)
        seedOperationalSubscription()
    }

    @After
    open fun tearDownFirebase() {
        if (::auth.isInitialized) {
            auth.signOut()
        }
    }

    private fun isPortOpen(host: String, port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 250)
            true
        }
    } catch (_: Exception) {
        false
    }

    protected fun seedOperationalSubscription() {
        val periodEnd = Instant.now().plusSeconds(30L * 24L * 3600L).toString()
        val nowIso = Instant.now().minusSeconds(5L).toString()
        val endpoint =
            "http://$EMULATOR_HOST:$FIRESTORE_PORT/v1/projects/$PROJECT_ID/databases/$databaseId/documents/subscriptions/main"
        val payload = """
            {
              "fields": {
                "status": { "stringValue": "ACTIVE" },
                "planName": { "stringValue": "Safiri Fleet Enterprise Tier" },
                "monthlyAmountKsh": { "integerValue": "15000" },
                "currentPeriodEnd": { "timestampValue": "$periodEnd" },
                "updatedAt": { "timestampValue": "$nowIso" }
              }
            }
        """.trimIndent()
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            setRequestProperty("Authorization", "Bearer owner")
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 2000
            readTimeout = 2000
            doOutput = true
        }
        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    protected fun seedStudentWithAssignedBus(
        studentId: String,
        parentUid: String,
        busPlate: String,
        driverName: String
    ) {
        val nowIso = Instant.now().minusSeconds(5L).toString()
        val endpoint =
            "http://$EMULATOR_HOST:$FIRESTORE_PORT/v1/projects/$PROJECT_ID/databases/$databaseId/documents/students/$studentId"
        val payload = """
            {
              "fields": {
                "parentUid": { "stringValue": "$parentUid" },
                "name": { "stringValue": "Assigned Student" },
                "initials": { "stringValue": "AS" },
                "parentName": { "stringValue": "Alice Kamau" },
                "parentEmail": { "stringValue": "alice.safiri@test.com" },
                "parentPhone": { "stringValue": "0712345678" },
                "assignedBusPlate": { "stringValue": "$busPlate" },
                "assignedDriverName": { "stringValue": "$driverName" },
                "pickupStop": { "stringValue": "Kilimani Stop" },
                "dropoffStop": { "stringValue": "St. Mary's Academy" },
                "status": { "stringValue": "NOT_BOARDED" },
                "createdAt": { "timestampValue": "$nowIso" },
                "updatedAt": { "timestampValue": "$nowIso" }
              }
            }
        """.trimIndent()
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            setRequestProperty("Authorization", "Bearer owner")
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 2000
            readTimeout = 2000
            doOutput = true
        }
        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    protected suspend fun <T> Task<T>.awaitEmulator(): T = suspendCancellableCoroutine { cont ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                cont.resume(task.result)
            } else {
                cont.resumeWithException(task.exception ?: RuntimeException("Firebase emulator task failed"))
            }
        }
    }

    protected suspend fun signInTestUser(email: String): String = withContext(Dispatchers.IO) {
        withTimeout(AUTH_TIMEOUT_MS) {
            val result = try {
                auth.signInWithEmailAndPassword(email, DEFAULT_PASSWORD).awaitEmulator()
            } catch (_: FirebaseAuthInvalidUserException) {
                auth.createUserWithEmailAndPassword(email, DEFAULT_PASSWORD).awaitEmulator()
            }
            checkNotNull(result.user?.uid) { "User auth failed" }
        }
    }

    protected fun Throwable.unwrapFirestoreException(): FirebaseFirestoreException? {
        var current: Throwable? = this
        while (current != null) {
            if (current is FirebaseFirestoreException) return current
            current = current.cause
        }
        return null
    }

    private companion object {
        const val EMULATOR_HOST = "127.0.0.1"
        const val FIRESTORE_PORT = 8085
        const val AUTH_PORT = 9099
        const val PROJECT_ID = "demo-no-project"
        const val DEFAULT_PASSWORD = "password123"
        const val AUTH_TIMEOUT_MS = 5000L
    }
}
