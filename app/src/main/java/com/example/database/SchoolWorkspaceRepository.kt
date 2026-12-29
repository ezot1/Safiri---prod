package com.example.database

import android.content.Context
import com.example.R
import com.example.models.RouteStopPoint
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.util.UUID

data class SchoolBusRecord(
    val id: String = "",
    val plate: String = "",
    val capacity: Int = 28,
    val active: Boolean = true
)

data class SchoolDriverRecord(
    val id: String = "",
    val name: String = "",
    val email: String = "",
    val busPlate: String = "",
    val active: Boolean = true
)

data class SchoolStopRecord(
    val id: String = "",
    val name: String = "",
    val busPlate: String = "",
    val order: Int = 0,
    val lat: Double? = null,
    val lng: Double? = null
) {
    fun toRouteStopPointOrNull(): RouteStopPoint? {
        val latitude = lat ?: return null
        val longitude = lng ?: return null
        return RouteStopPoint(name = name, lat = latitude, lng = longitude, busPlate = busPlate, order = order)
    }
}

data class SchoolMemberRecord(
    val uid: String = "",
    val parentName: String = "",
    val email: String = "",
    val studentName: String = "",
    val studentGrade: String = "",
    val stopName: String = "",
    val schoolCode: String = ""
)

data class SchoolCodeInfo(
    val code: String,
    val schoolUid: String,
    val schoolName: String,
    val active: Boolean
)

class SchoolWorkspaceRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun schoolDoc(schoolUid: String) = db.collection("schools").document(schoolUid)

    fun observeJoinCode(schoolUid: String): Flow<String> = callbackFlow {
        val reg: ListenerRegistration = schoolDoc(schoolUid).addSnapshotListener { snap, error ->
            if (error != null) {
                trySend("")
                return@addSnapshotListener
            }
            trySend(snap?.getString("joinCode").orEmpty())
        }
        awaitClose { reg.remove() }
    }

    fun observeBuses(schoolUid: String): Flow<List<SchoolBusRecord>> = callbackFlow {
        val reg = schoolDoc(schoolUid).collection("buses")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents.orEmpty().map { d ->
                    SchoolBusRecord(
                        id = d.id,
                        plate = d.getString("plate").orEmpty(),
                        capacity = (d.getLong("capacity") ?: 28L).toInt(),
                        active = d.getBoolean("active") ?: true
                    )
                }.sortedBy { it.plate }
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    fun observeDrivers(schoolUid: String): Flow<List<SchoolDriverRecord>> = callbackFlow {
        val reg = schoolDoc(schoolUid).collection("drivers")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents.orEmpty().map { d ->
                    SchoolDriverRecord(
                        id = d.id,
                        name = d.getString("name").orEmpty(),
                        email = d.getString("email").orEmpty(),
                        busPlate = d.getString("busPlate").orEmpty(),
                        active = d.getBoolean("active") ?: true
                    )
                }.sortedBy { it.name }
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    fun observeStops(schoolUid: String): Flow<List<SchoolStopRecord>> = callbackFlow {
        val reg = schoolDoc(schoolUid).collection("stops")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents.orEmpty().map { d ->
                    SchoolStopRecord(
                        id = d.id,
                        name = d.getString("name").orEmpty(),
                        busPlate = d.getString("busPlate").orEmpty(),
                        order = (d.getLong("order") ?: 0L).toInt(),
                        lat = d.getDouble("lat"),
                        lng = d.getDouble("lng")
                    )
                }.sortedWith(compareBy<SchoolStopRecord> { it.order }.thenBy { it.name })
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    fun observeMembers(schoolUid: String): Flow<List<SchoolMemberRecord>> = callbackFlow {
        val reg = schoolDoc(schoolUid).collection("members")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents.orEmpty().map { d ->
                    SchoolMemberRecord(
                        uid = d.getString("uid") ?: d.id,
                        parentName = d.getString("parentName").orEmpty(),
                        email = d.getString("email").orEmpty(),
                        studentName = d.getString("studentName").orEmpty(),
                        studentGrade = d.getString("studentGrade").orEmpty(),
                        stopName = d.getString("stopName").orEmpty(),
                        schoolCode = d.getString("schoolCode").orEmpty()
                    )
                }.sortedBy { it.studentName }
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    suspend fun ensureJoinCode(schoolUid: String, schoolName: String): Result<String> = runSafely {
        val existingDoc = schoolDoc(schoolUid).get(Source.SERVER).await()
        val currentCode = existingDoc.getString("joinCode").orEmpty()
        if (JOIN_CODE_REGEX.matches(currentCode)) return@runSafely currentCode

        val code = generateUniqueCode()
        val codeRef = db.collection("school_codes").document(code)
        db.runTransaction { tx ->
            val taken = tx.get(codeRef)
            check(!taken.exists()) { "Code collision, please try again." }
            tx.set(
                codeRef,
                mapOf(
                    "schoolUid" to schoolUid,
                    "schoolName" to schoolName.trim().take(120),
                    "active" to true,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            tx.update(
                schoolDoc(schoolUid),
                mapOf(
                    "joinCode" to code,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
        }.await()
        code
    }

    suspend fun addBus(schoolUid: String, plate: String, capacity: Int): Result<Unit> = runSafely {
        val cleanPlate = plate.trim().uppercase()
        require(cleanPlate.length in 2..24) { "Enter a valid bus plate." }
        val cleanCapacity = capacity.coerceIn(1, 120)
        val id = "bus_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        schoolDoc(schoolUid).collection("buses").document(id).set(
            mapOf(
                "plate" to cleanPlate,
                "capacity" to cleanCapacity,
                "active" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    suspend fun deleteBus(schoolUid: String, busId: String): Result<Unit> = runSafely {
        schoolDoc(schoolUid).collection("buses").document(busId).delete().await()
    }

    suspend fun addDriver(
        schoolUid: String,
        name: String,
        email: String,
        busPlate: String
    ): Result<Unit> = runSafely {
        val cleanName = name.trim()
        val cleanEmail = email.trim().lowercase()
        val cleanPlate = busPlate.trim().uppercase()
        require(cleanName.length in 2..100) { "Enter driver name." }
        require(cleanEmail.length in 3..160 && cleanEmail.contains("@")) { "Enter a valid email." }
        require(cleanPlate.isEmpty() || cleanPlate.length in 2..24) { "Enter a valid bus plate." }
        val id = "drv_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        schoolDoc(schoolUid).collection("drivers").document(id).set(
            mapOf(
                "name" to cleanName,
                "email" to cleanEmail,
                "busPlate" to cleanPlate,
                "active" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    suspend fun deleteDriver(schoolUid: String, driverId: String): Result<Unit> = runSafely {
        schoolDoc(schoolUid).collection("drivers").document(driverId).delete().await()
    }

    suspend fun addStop(
        schoolUid: String,
        name: String,
        busPlate: String,
        order: Int,
        lat: Double?,
        lng: Double?
    ): Result<Unit> = runSafely {
        val cleanName = name.trim()
        val cleanPlate = busPlate.trim().uppercase()
        require(cleanName.length in 2..120) { "Enter a stop name." }
        require(cleanPlate.isEmpty() || cleanPlate.length in 2..24) { "Enter a valid bus plate." }
        val id = "stop_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val data = mutableMapOf<String, Any>(
            "name" to cleanName,
            "busPlate" to cleanPlate,
            "order" to order.coerceIn(0, 200),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
            data["lat"] = lat
            data["lng"] = lng
        }
        schoolDoc(schoolUid).collection("stops").document(id).set(data).await()
    }

    suspend fun deleteStop(schoolUid: String, stopId: String): Result<Unit> = runSafely {
        schoolDoc(schoolUid).collection("stops").document(stopId).delete().await()
    }

    suspend fun removeMember(schoolUid: String, memberUid: String): Result<Unit> = runSafely {
        schoolDoc(schoolUid).collection("members").document(memberUid).delete().await()
    }

    suspend fun lookupSchoolByCode(rawCode: String): Result<SchoolCodeInfo?> = runSafely {
        val code = rawCode.trim().uppercase()
        if (!JOIN_CODE_REGEX.matches(code)) {
            throw IllegalArgumentException("School codes are 6 to 8 letters or numbers.")
        }
        val doc = db.collection("school_codes").document(code).get(Source.SERVER).await()
        if (!doc.exists() || doc.getBoolean("active") != true) return@runSafely null
        val schoolUid = doc.getString("schoolUid").orEmpty()
        val schoolName = doc.getString("schoolName").orEmpty()
        if (schoolUid.isBlank() || schoolName.isBlank()) return@runSafely null
        SchoolCodeInfo(code = code, schoolUid = schoolUid, schoolName = schoolName, active = true)
    }

    suspend fun fetchStopsForMember(schoolUid: String): Result<List<SchoolStopRecord>> = runSafely {
        val snap = schoolDoc(schoolUid).collection("stops").get(Source.SERVER).await()
        snap.documents.map { d ->
            SchoolStopRecord(
                id = d.id,
                name = d.getString("name").orEmpty(),
                busPlate = d.getString("busPlate").orEmpty(),
                order = (d.getLong("order") ?: 0L).toInt(),
                lat = d.getDouble("lat"),
                lng = d.getDouble("lng")
            )
        }.sortedWith(compareBy<SchoolStopRecord> { it.order }.thenBy { it.name })
    }

    suspend fun joinSchoolByCode(
        schoolInfo: SchoolCodeInfo,
        parentUid: String,
        parentName: String,
        email: String,
        studentName: String,
        studentGrade: String,
        stopName: String
    ): Result<Unit> = runSafely {
        require(studentName.trim().isNotEmpty()) { "Enter your child's name." }
        schoolDoc(schoolInfo.schoolUid).collection("members").document(parentUid).set(
            mapOf(
                "uid" to parentUid,
                "parentName" to parentName.trim().ifBlank { "Parent" }.take(100),
                "email" to email.trim().ifBlank { "parent@safiri.app" }.take(160),
                "studentName" to studentName.trim().take(100),
                "studentGrade" to studentGrade.trim().take(40),
                "stopName" to stopName.trim().take(120),
                "schoolCode" to schoolInfo.code,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    private suspend fun generateUniqueCode(): String {
        repeat(5) {
            val candidate = buildString {
                repeat(6) { append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)]) }
            }
            val exists = runCatching {
                db.collection("school_codes").document(candidate).get(Source.SERVER).await().exists()
            }.getOrDefault(false)
            if (!exists) return candidate
        }
        return buildString {
            repeat(8) { append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)]) }
        }
    }

    private suspend fun <T> runSafely(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    companion object {
        val JOIN_CODE_REGEX = Regex("^[A-Z0-9]{6,8}$")
        private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()
    }
}
