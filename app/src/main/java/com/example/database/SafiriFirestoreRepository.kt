package com.example.database

import android.content.Context
import com.example.R
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class SafiriFirestoreRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                continuation.resume(task.result)
            } else {
                continuation.resumeWithException(task.exception ?: RuntimeException("Firestore task failed"))
            }
        }
    }

    // --- USER PROFILES ---

    suspend fun getUserProfile(uid: String): Result<FirestoreUserProfile?> {
        val path = "$COLLECTION_USERS/$uid"
        return try {
            // A cached staff label does not establish current access.
            val snap = db.collection(COLLECTION_USERS).document(uid)
                .get(com.google.firebase.firestore.Source.SERVER).awaitResult()
            val profile = snap.toObject(
                FirestoreUserProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            // FirestoreUserProfile defaults to PARENT for deserialization. A missing
            // server field must never select a dashboard.
            if (snap.exists()) check(profile != null && snap.getString("role") == profile.role) {
                "School profile is incomplete. Ask your administrator to check your account."
            }
            Result.success(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    // Do not open a staff dashboard until its current permission is confirmed.
    suspend fun staffApproved(uid: String, driver: Boolean): Boolean {
        val record = db.collection(if (driver) COLLECTION_DRIVERS else "admins").document(uid)
            .get(com.google.firebase.firestore.Source.SERVER).awaitResult()
        return if (driver) record.getBoolean("active") == true &&
            record.getString("busPlate").orEmpty().length in 2..24
        else record.exists()
    }

    // Watch the authority document itself. A profile can stay unchanged
    // when a school suspends a driver or removes an administrator.
    fun observeAdminApproval(uid: String): Flow<Boolean> =
        db.collection("admins").document(uid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { it.exists() }
            .distinctUntilChanged()

    fun observeDriverApproval(uid: String): Flow<Boolean> =
        observeDriverBusPlate(uid).map { it.length in 2..24 }.distinctUntilChanged()

    fun observeStaffRole(uid: String): Flow<String?> =
        db.collection(COLLECTION_USERS).document(uid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { it.getString("role") }
            .distinctUntilChanged()

    suspend fun createUserProfile(profile: FirestoreUserProfile): Result<Unit> {
        val path = "$COLLECTION_USERS/${profile.userId}"
        return try {
            db.collection(COLLECTION_USERS).document(profile.userId)
                .set(profile.toCreateMap())
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserProfile(
        uid: String,
        displayName: String,
        phone: String?
    ): Result<Unit> {
        val path = "$COLLECTION_USERS/$uid"
        return try {
            val updates = mutableMapOf<String, Any>(
                "displayName" to displayName.trim(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!phone.isNullOrBlank()) {
                updates["phone"] = phone.trim()
            }
            db.collection(COLLECTION_USERS).document(uid)
                .update(updates)
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserNotificationChannel(
        uid: String,
        channel: String
    ): Result<Unit> {
        val path = "$COLLECTION_USERS/$uid"
        return try {
            db.collection(COLLECTION_USERS).document(uid)
                .update(
                    mapOf(
                        "notificationChannel" to channel,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveDeviceMessagingToken(uid: String, token: String): Result<Unit> {
        val tokenId = tokenDocumentId(token)
        val path = "$COLLECTION_USERS/$uid/$COLLECTION_DEVICE_TOKENS/$tokenId"
        return try {
            db.collection(COLLECTION_USERS).document(uid)
                .collection(COLLECTION_DEVICE_TOKENS).document(tokenId)
                .set(
                    mapOf(
                        "token" to token,
                        "platform" to "android",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun removeDeviceMessagingToken(uid: String, token: String): Result<Unit> {
        val tokenId = tokenDocumentId(token)
        val path = "$COLLECTION_USERS/$uid/$COLLECTION_DEVICE_TOKENS/$tokenId"
        return try {
            db.collection(COLLECTION_USERS).document(uid)
                .collection(COLLECTION_DEVICE_TOKENS).document(tokenId)
                .delete()
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteUserAccountData(uid: String): Result<Unit> {
        val path = "$COLLECTION_USERS/$uid"
        return try {
            db.collection(COLLECTION_USERS).document(uid)
                .delete()
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeSubscription(): Flow<FirestoreSubscription?> =
        db.collection(COLLECTION_SUBSCRIPTIONS).document(SUBSCRIPTION_DOCUMENT_ID)
            .snapshots()
            .map { snapshot ->
                snapshot.toObject(
                    FirestoreSubscription::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    fun observeSubscriptionInvoices(): Flow<List<FirestoreSubscriptionInvoice>> =
        db.collection(COLLECTION_SUBSCRIPTIONS)
            .document(SUBSCRIPTION_DOCUMENT_ID)
            .collection(COLLECTION_INVOICES)
            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(20)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreSubscriptionInvoice::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    suspend fun createParentRegistration(
        profile: FirestoreUserProfile,
        student: FirestoreStudent
    ): Result<Unit> {
        val path = "$COLLECTION_USERS/${profile.userId}, $COLLECTION_STUDENTS/${student.id}"
        return try {
            val userRef = db.collection(COLLECTION_USERS).document(profile.userId)
            val userExists = userRef.get().awaitResult().exists()
            db.runBatch { batch ->
                if (userExists) {
                    val updates = mutableMapOf<String, Any>(
                        "displayName" to profile.displayName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    profile.phone?.takeIf { it.isNotBlank() }?.let { updates["phone"] = it }
                    batch.update(userRef, updates)
                } else {
                    batch.set(userRef, profile.toCreateMap())
                }
                batch.set(
                    db.collection(COLLECTION_STUDENTS).document(student.id),
                    student.toCreateMap()
                )
            }.awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // --- STUDENTS ---

    fun observeStudentsForParent(parentUid: String): Flow<List<FirestoreStudent>> =
        db.collection(COLLECTION_STUDENTS)
            .whereEqualTo("parentUid", parentUid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreStudent::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeStudentsForDriver(driverUid: String): Flow<List<FirestoreStudent>> =
        observeDriverBusPlate(driverUid).flatMapLatest { busPlate ->
            if (busPlate.isBlank()) {
                flowOf(emptyList<FirestoreStudent>())
            } else {
                db.collection(COLLECTION_STUDENTS)
                    .whereEqualTo("assignedBusPlate", busPlate)
                    .snapshots(MetadataChanges.INCLUDE)
                    .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
                    .map { snapshot ->
                        snapshot.toObjects(
                            FirestoreStudent::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .onStart { emit(emptyList()) }
            }
        }

    fun observeAllStudents(): Flow<List<FirestoreStudent>> =
        db.collection(COLLECTION_STUDENTS)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreStudent::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    suspend fun updateStudentBusAssignmentByAdmin(
        studentId: String,
        busPlate: String,
        driverName: String,
        pickupStop: String,
        dropoffStop: String
    ): Result<Unit> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .update(
                    mapOf(
                        "assignedBusPlate" to busPlate,
                        "assignedDriverName" to driverName,
                        "pickupStop" to pickupStop,
                        "dropoffStop" to dropoffStop,
                        "schoolName" to dropoffStop,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateStudentParentDetailsByAdmin(
        studentId: String,
        parentName: String,
        parentEmail: String,
        parentPhone: String
    ): Result<Unit> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .update(
                    mapOf(
                        "parentName" to parentName.trim(),
                        "parentEmail" to parentEmail.trim().lowercase(),
                        "parentPhone" to parentPhone.trim(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateStudentTransportFeeByAdmin(
        studentId: String,
        transportFeeStatus: String
    ): Result<Unit> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .update(
                    mapOf(
                        "transportFeeStatus" to transportFeeStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateStudentPhotoUrl(
        studentId: String,
        photoUrl: String
    ): Result<Unit> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .update(
                    mapOf(
                        "photoUrl" to photoUrl.trim(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun getStudentById(studentId: String): Result<FirestoreStudent?> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            val snap = db.collection(COLLECTION_STUDENTS).document(studentId).get().awaitResult()
            Result.success(
                snap.toObject(
                    FirestoreStudent::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun createStudent(studentId: String, student: FirestoreStudent): Result<String> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .set(student.toCreateMap())
                .awaitResult()
            Result.success(studentId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateStudentByParent(
        studentId: String,
        status: String,
        pickupStop: String? = null,
        absentReason: String? = null,
        parentNote: String? = null
    ): Result<Unit> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            val updates = mutableMapOf<String, Any>(
                "status" to status,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            pickupStop?.let { updates["pickupStop"] = it }
            absentReason?.let { updates["absentReason"] = it }
            parentNote?.let { updates["parentNote"] = it }
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .update(updates)
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateStudentStatusByDriver(
        studentId: String,
        status: String,
        boardedTime: String? = null
    ): Result<Unit> {
        val path = "$COLLECTION_STUDENTS/$studentId"
        return try {
            val updates = mutableMapOf<String, Any>(
                "status" to status,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            boardedTime?.let { updates["boardedTime"] = it }
            db.collection(COLLECTION_STUDENTS).document(studentId)
                .update(updates)
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resetStudentsForTrip(
        studentIds: List<String>,
        isAdmin: Boolean
    ): Result<Int> {
        if (studentIds.isEmpty()) return Result.success(0)
        return try {
            val fields = com.example.models.TripResetPolicy.buildResetFields(
                isAdmin = isAdmin,
                serverTimestampValue = FieldValue.serverTimestamp()
            )
            var updated = 0
            studentIds.distinct().chunked(450).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.update(db.collection(COLLECTION_STUDENTS).document(id), fields)
                }
                batch.commit().awaitResult()
                updated += chunk.size
            }
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, COLLECTION_STUDENTS)
            Result.failure(e)
        }
    }

    // --- INTERPORTAL MESSAGES ---

    fun observeMessagesForSender(senderUid: String): Flow<List<FirestoreInterportalMessage>> =
        db.collection(COLLECTION_MESSAGES)
            .whereEqualTo("senderUid", senderUid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreInterportalMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeMessagesForDriver(driverUid: String): Flow<List<FirestoreInterportalMessage>> =
        observeDriverBusPlate(driverUid).flatMapLatest { busPlate ->
            if (busPlate.isBlank()) {
                flowOf(emptyList<FirestoreInterportalMessage>())
            } else {
                db.collection(COLLECTION_MESSAGES)
                    .whereEqualTo("targetBusPlate", busPlate)
                    .snapshots(MetadataChanges.INCLUDE)
                    .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
                    .map { snapshot ->
                        snapshot.toObjects(
                            FirestoreInterportalMessage::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .onStart { emit(emptyList()) }
            }
        }

    fun observeAllMessagesForStaff(): Flow<List<FirestoreInterportalMessage>> =
        db.collection(COLLECTION_MESSAGES)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreInterportalMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    private fun observeDriverBusPlate(driverUid: String): Flow<String> =
        db.collection(COLLECTION_DRIVERS)
            .document(driverUid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                if (snapshot.getBoolean("active") == true) {
                    snapshot.getString("busPlate").orEmpty()
                } else {
                    ""
                }
            }
            .distinctUntilChanged()

    suspend fun sendInterportalMessage(
        messageId: String,
        message: FirestoreInterportalMessage
    ): Result<String> {
        val path = "$COLLECTION_MESSAGES/$messageId"
        return try {
            db.collection(COLLECTION_MESSAGES).document(messageId)
                .set(message.toCreateMap())
                .awaitResult()
            Result.success(messageId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // --- ALERTS ---

    // The pointer selects a student for rules to verify. It grants no rights
    // by itself. A fresh assignment automatically replaces an obsolete pointer.
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeParentRoutes(uid: String): Flow<List<String>> =
        db.collection(COLLECTION_STUDENTS).whereEqualTo("parentUid", uid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { it.toObjects(FirestoreStudent::class.java) }
            .map { students -> students.filter { it.assignedBusPlate.isNotBlank() && '/' !in it.assignedBusPlate }
                .associate { it.assignedBusPlate to it.id } }
            .distinctUntilChanged()
            .flatMapLatest { assignments ->
                flow {
                    emit(emptyList())
                    val routes = mutableListOf<String>()
                    for ((plate, id) in assignments) {
                        try {
                            db.collection(COLLECTION_USERS).document(uid).collection("routes").document(plate)
                                .set(mapOf("studentId" to id)).awaitResult()
                            routes.add(plate)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            handleFirestoreError(error, OperationType.UPDATE, "routes")
                        }
                    }
                    emit(routes)
                }
            }

    fun observeDriverRoutes(uid: String): Flow<List<String>> =
        observeDriverBusPlate(uid).map { if (it.isBlank()) emptyList() else listOf(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private inline fun <reified T> byRoute(
        plates: Flow<List<String>>, crossinline listen: (String) -> Flow<List<T>>
    ): Flow<List<T>> = plates.flatMapLatest { values ->
        if (values.isEmpty()) flowOf(emptyList())
        else combine(values.map { plate ->
            listen(plate).onStart { emit(emptyList()) }.catch { error ->
                handleFirestoreError(error, OperationType.LIST, "route")
                emit(emptyList())
            }
        }) { lists -> lists.flatMap { it } }
    }

    fun observeActiveAlerts(plates: Flow<List<String>>? = null): Flow<List<FirestoreBusAlert>> {
        fun alerts(plate: String?): Flow<List<FirestoreBusAlert>> {
            val collection = db.collection(COLLECTION_ALERTS)
            val query = if (plate == null) collection.whereIn("status", listOf("Ongoing", "Upcoming", "Scheduled"))
                        else collection.whereEqualTo("busPlate", plate)
            return query.snapshots(MetadataChanges.INCLUDE)
                .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
                .map { snapshot -> snapshot.toObjects(FirestoreBusAlert::class.java)
                    .filter { it.status in listOf("Ongoing", "Upcoming", "Scheduled") } }
        }
        return if (plates == null) alerts(null) else byRoute(plates) { alerts(it) }
    }

    suspend fun acknowledgeSos(id: String, uid: String): Result<Unit> = try {
        db.collection(COLLECTION_ALERTS).document(id).update(mapOf(
            "acknowledgedBy" to uid, "acknowledgedAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )).awaitResult()
        Result.success(Unit)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun createAlert(alertId: String, alert: FirestoreBusAlert): Result<String> {
        val path = "$COLLECTION_ALERTS/$alertId"
        return try {
            db.collection(COLLECTION_ALERTS).document(alertId)
                .set(alert.toCreateMap())
                .awaitResult()
            Result.success(alertId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun resolveAlert(alertId: String): Result<Unit> {
        val path = "$COLLECTION_ALERTS/$alertId"
        return try {
            db.collection(COLLECTION_ALERTS).document(alertId)
                .update(
                    mapOf(
                        "status" to "Resolved",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- COMMUNITY INCIDENTS ---

    fun observeActiveIncidents(): Flow<List<FirestoreCommunityIncident>> =
        db.collection(COLLECTION_INCIDENTS)
            .whereEqualTo("isActive", true)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreCommunityIncident::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    suspend fun createIncident(
        incidentId: String,
        incident: FirestoreCommunityIncident
    ): Result<String> {
        val path = "$COLLECTION_INCIDENTS/$incidentId"
        return try {
            db.collection(COLLECTION_INCIDENTS).document(incidentId)
                .set(incident.toCreateMap())
                .awaitResult()
            Result.success(incidentId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun incrementIncidentVotes(incidentId: String, delta: Long): Result<Unit> {
        val path = "$COLLECTION_INCIDENTS/$incidentId"
        return try {
            db.collection(COLLECTION_INCIDENTS).document(incidentId)
                .update(
                    mapOf(
                        "votes" to FieldValue.increment(delta),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- DRIVERS ---

    fun observeDriverRecord(driverUid: String): Flow<FirestoreDriverRecord?> =
        db.collection(COLLECTION_DRIVERS)
            .document(driverUid)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObject(
                    FirestoreDriverRecord::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    fun observeAllDrivers(): Flow<List<FirestoreDriverRecord>> =
        db.collection(COLLECTION_DRIVERS)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreDriverRecord::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    suspend fun upsertDriverRecord(record: FirestoreDriverRecord): Result<Unit> {
        val path = "$COLLECTION_DRIVERS/${record.uid}"
        return try {
            val docRef = db.collection(COLLECTION_DRIVERS).document(record.uid)
            val existing = docRef.get().awaitResult()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "name" to record.name,
                        "busPlate" to record.busPlate,
                        "yearsExperience" to record.yearsExperience,
                        "onTimePct" to record.onTimePct,
                        "active" to record.active,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitResult()
            } else {
                docRef.set(record.toCreateMap()).awaitResult()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- FLEET BUSES ---

    fun observeAssignedFleetBuses(
        plates: Flow<List<String>>, driverUid: String?
    ): Flow<List<FirestoreFleetBus>> = byRoute(plates) { plate ->
        val route = db.collection(COLLECTION_FLEET_BUSES).whereEqualTo("plate", plate)
        val query = if (driverUid == null) route else route.whereEqualTo("driverUid", driverUid)
        query.snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { it.toObjects(FirestoreFleetBus::class.java) }
    }

    fun observeAllFleetBuses(): Flow<List<FirestoreFleetBus>> =
        db.collection(COLLECTION_FLEET_BUSES)
            .snapshots(MetadataChanges.INCLUDE)
            .filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }
            .map { snapshot ->
                snapshot.toObjects(
                    FirestoreFleetBus::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    suspend fun upsertFleetBus(busId: String, bus: FirestoreFleetBus): Result<Unit> {
        val path = "$COLLECTION_FLEET_BUSES/$busId"
        return try {
            db.collection(COLLECTION_FLEET_BUSES).document(busId)
                .set(bus.toCreateMap())
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun getFleetBusForDriver(driverUid: String): Result<FirestoreFleetBus?> {
        val path = COLLECTION_FLEET_BUSES
        return try {
            val driver = db.collection(COLLECTION_DRIVERS).document(driverUid)
                .get(com.google.firebase.firestore.Source.SERVER).awaitResult()
            val plate = driver.getString("busPlate")
            if (driver.getBoolean("active") != true || plate.isNullOrBlank()) return Result.success(null)
            val snapshot = db.collection(COLLECTION_FLEET_BUSES)
                .whereEqualTo("plate", plate)
                .whereEqualTo("driverUid", driverUid)
                .limit(2)
                .get()
                .awaitResult()
            if (snapshot.size() > 1) {
                Result.failure(IllegalStateException("Driver is assigned to more than one fleet bus."))
            } else {
                val document = snapshot.documents.firstOrNull()
                Result.success(
                    document?.toObject(FirestoreFleetBus::class.java)?.copy(id = document.id)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun updateBusLocationByDriver(
        busId: String,
        lat: Double,
        lng: Double,
        speed: Long,
        fixMillis: Long = System.currentTimeMillis()
    ): Result<Unit> {
        val path = "$COLLECTION_FLEET_BUSES/$busId"
        return try {
            db.collection(COLLECTION_FLEET_BUSES).document(busId)
                .update(
                    mapOf(
                        "lat" to lat,
                        "lng" to lng,
                        "speed" to speed,
                        "fixAt" to java.util.Date(fixMillis),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateBusTelemetryByDriver(
        busId: String,
        lat: Double,
        lng: Double,
        speed: Long,
        occupancyCount: Long,
        status: String
    ): Result<Unit> {
        val path = "$COLLECTION_FLEET_BUSES/$busId"
        return try {
            db.collection(COLLECTION_FLEET_BUSES).document(busId)
                .update(
                    mapOf(
                        "lat" to lat,
                        "lng" to lng,
                        "speed" to speed,
                        "fixAt" to java.util.Date(),
                        "occupancyCount" to occupancyCount,
                        "status" to status,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- TRANSIT REPORTS BACKUP ---

    suspend fun saveTransitReportBackup(
        reportId: String,
        report: FirestoreTransitReport
    ): Result<Unit> {
        val path = "$COLLECTION_TRANSIT_REPORTS/$reportId"
        return try {
            db.collection(COLLECTION_TRANSIT_REPORTS).document(reportId)
                .set(report.toCreateMap())
                .awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    companion object {
        private const val COLLECTION_DEVICE_TOKENS = "device_tokens"
        private const val COLLECTION_SUBSCRIPTIONS = "subscriptions"
        private const val COLLECTION_INVOICES = "invoices"
        private const val SUBSCRIPTION_DOCUMENT_ID = "main"
        const val COLLECTION_USERS = "users"
        const val COLLECTION_DRIVERS = "drivers"
        const val COLLECTION_STUDENTS = "students"
        const val COLLECTION_MESSAGES = "interportal_messages"
        const val COLLECTION_ALERTS = "alerts"
        const val COLLECTION_INCIDENTS = "community_incidents"
        const val COLLECTION_FLEET_BUSES = "fleet_buses"
        const val COLLECTION_TRANSIT_REPORTS = "transit_reports"

        private fun tokenDocumentId(token: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(token.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
    }
}
