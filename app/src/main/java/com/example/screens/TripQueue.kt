package com.example.screens

import android.content.Context
import android.util.AtomicFile
import androidx.work.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

internal typealias Payload = Map<String, Any>
internal suspend fun tripApi(input: Payload): Map<*, *> =
    FirebaseFunctions.getInstance("us-central1").getHttpsCallable("schoolTrips")
        .call(input).await().data as Map<*, *>

// Only store opaque trip/student IDs, event type, expected version and collector type.
// No student names, guardian contacts, coordinates or tokens are written to this file.
internal object TripQueue {
    private val lock = Mutex()
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "attendance-v1.json"))
    private fun read(context: Context): MutableList<JSONObject> {
        val f = file(context)
        val rows = try { JSONArray(f.readFully().toString(Charsets.UTF_8)) }
            catch (_: java.io.FileNotFoundException) { JSONArray() }
        return MutableList(rows.length()) { rows.getJSONObject(it) }
    }
    private fun write(context: Context, rows: List<JSONObject>) {
        val f = file(context)
        val stream = f.startWrite()
        try {
            stream.write(JSONArray(rows).toString().toByteArray())
            f.finishWrite(stream)
        } catch (e: Exception) { f.failWrite(stream); throw e }
    }
    fun schedule(context: Context) {
        val request = OneTimeWorkRequestBuilder<TripSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("trip-attendance", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
    suspend fun list(context: Context, uid: String, school: String) = lock.withLock {
        read(context).filter { it.getString("uid")==uid && it.getString("schoolId")==school }
    }
    suspend fun enqueue(context: Context, uid: String, input: Payload) {
        lock.withLock {
            val rows = read(context)
            val row = JSONObject(input).put("uid", uid).put("capturedAt",System.currentTimeMillis())
            check(rows.none { it.optString("uid")==uid && it.optString("trip")==row.getString("trip") &&
                it.optString("student")==row.getString("student") && it.getInt("version")==row.getInt("version") })
            rows.add(row)
            write(context, rows)
        }
        schedule(context)
    }
    suspend fun dismiss(context: Context, uid: String, id: String) = lock.withLock {
        write(context, read(context).filterNot {
            it.optString("uid")==uid && it.optString("eventId")==id && it.has("error")
        })
    }
    private val syncLock = Mutex()
    suspend fun sync(context: Context): Boolean = syncLock.withLock {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@withLock true
        val rows = lock.withLock { read(context).filter { it.getString("uid")==uid && !it.has("error") } }
        for (row in rows) {
            val rejectedParent = lock.withLock {
                read(context).any { it.has("error") && it.getString("uid")==uid &&
                    it.optString("trip")==row.getString("trip") && it.optString("student")==row.getString("student") }
            }
            if (rejectedParent) continue
            if (FirebaseAuth.getInstance().currentUser?.uid != uid) return@withLock true
            var error: String? = null
            try {
                tripApi(row.keys().asSequence().filter { it!="uid" }.associateWith { row.get(it) })
            } catch (e: CancellationException) { throw e }
            catch (e: FirebaseFunctionsException) {
                when (e.code) {
                    FirebaseFunctionsException.Code.FAILED_PRECONDITION,
                    FirebaseFunctionsException.Code.PERMISSION_DENIED,
                    FirebaseFunctionsException.Code.INVALID_ARGUMENT -> error = "Rejected. Check the roster with your school."
                    else -> return@withLock false
                }
            } catch (_: Exception) { return@withLock false }
            lock.withLock {
                val current = read(context)
                val entry = current.find { it.getString("eventId")==row.getString("eventId") }
                if (entry != null) {
                    if (error == null) current.remove(entry) else current.filter { it.getString("uid")==uid && it.optString("trip")==row.getString("trip") &&
                        it.optString("student")==row.getString("student") }.forEach { it.put("error",error) }
                    write(context,current)
                }
            }
        }
        true
    }
}

class TripSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {
    override suspend fun doWork(): Result =
        if (TripQueue.sync(applicationContext)) Result.success() else Result.retry()
}
