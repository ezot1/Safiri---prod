package com.example.database

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@IgnoreExtraProperties
data class FirestoreUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val role: String = "PARENT",
    val phone: String? = null,
    val notificationChannel: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val raw: Map<String, Any?> = mapOf(
            "userId" to userId,
            "email" to email,
            "displayName" to displayName,
            "role" to role,
            "phone" to phone,
            "notificationChannel" to notificationChannel,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@IgnoreExtraProperties
data class FirestoreSubscription(
    @DocumentId val id: String = "",
    val status: String = "INACTIVE",
    val planName: String = "Safiri Fleet Enterprise Tier",
    val monthlyAmountKsh: Long = 15000L,
    val currentPeriodEnd: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class FirestoreSubscriptionInvoice(
    @DocumentId val id: String = "",
    val amountKsh: Long = 0L,
    val currency: String = "KES",
    val status: String = "PENDING",
    val paymentMethod: String = "M-Pesa STK",
    val receiptNumber: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val paidAt: Timestamp? = null
)

@IgnoreExtraProperties
data class FirestoreStudent(
    @DocumentId val id: String = "",
    val parentUid: String = "",
    val name: String = "",
    val initials: String = "",
    val parentName: String = "",
    val parentEmail: String = "",
    val parentPhone: String = "",
    val assignedBusPlate: String = "",
    val assignedDriverName: String = "",
    val pickupStop: String = "",
    val dropoffStop: String = "",
    val status: String = "NOT_BOARDED",
    val classGrade: String? = null,
    val schoolName: String? = null,
    val boardedTime: String? = null,
    val absentReason: String? = null,
    val parentNote: String? = null,
    val transportFeeStatus: String? = null,
    val photoUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val raw: Map<String, Any?> = mapOf(
            "parentUid" to parentUid,
            "name" to name,
            "initials" to initials,
            "parentName" to parentName,
            "parentEmail" to parentEmail,
            "parentPhone" to parentPhone,
            "assignedBusPlate" to assignedBusPlate,
            "assignedDriverName" to assignedDriverName,
            "pickupStop" to pickupStop,
            "dropoffStop" to dropoffStop,
            "status" to status,
            "classGrade" to classGrade,
            "schoolName" to schoolName,
            "boardedTime" to boardedTime,
            "absentReason" to absentReason,
            "parentNote" to parentNote,
            "transportFeeStatus" to transportFeeStatus,
            "photoUrl" to photoUrl,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@IgnoreExtraProperties
data class FirestoreInterportalMessage(
    @DocumentId val id: String = "",
    val senderUid: String = "",
    val recipientUid: String? = null,
    val senderName: String = "",
    val senderRole: String = "PARENT",
    val recipientRole: String = "ALL",
    val targetBusPlate: String = "",
    val studentName: String? = null,
    val content: String = "",
    val displayTime: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    val studentId: String? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val raw: Map<String, Any?> = mapOf(
            "senderUid" to senderUid,
            "recipientUid" to recipientUid,
            "senderName" to senderName,
            "senderRole" to senderRole,
            "recipientRole" to recipientRole,
            "targetBusPlate" to targetBusPlate,
            "studentName" to studentName,
            "content" to content,
            "displayTime" to displayTime,
            "createdAt" to FieldValue.serverTimestamp(),
            "studentId" to studentId
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@IgnoreExtraProperties
data class FirestoreBusAlert(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val title: String = "",
    val detail: String = "",
    val severity: String = "INFO",
    val status: String = "Ongoing",
    val busPlate: String? = null,
    val acknowledgedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val raw: Map<String, Any?> = mapOf(
            "authorUid" to authorUid,
            "title" to title,
            "detail" to detail,
            "severity" to severity,
            "status" to status,
            "busPlate" to busPlate,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@IgnoreExtraProperties
data class FirestoreCommunityIncident(
    @DocumentId val id: String = "",
    val reporterUid: String = "",
    val title: String = "",
    val location: String = "",
    val category: String = "Traffic",
    val votes: Long = 1L,
    val isActive: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "reporterUid" to reporterUid,
            "title" to title,
            "location" to location,
            "category" to category,
            "votes" to votes,
            "isActive" to isActive,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@IgnoreExtraProperties
data class FirestoreDriverRecord(
    @DocumentId val id: String = "",
    val uid: String = "",
    val name: String = "",
    val busPlate: String = "",
    val yearsExperience: Long = 0L,
    val onTimePct: Long = 95L,
    val active: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "uid" to uid,
            "name" to name,
            "busPlate" to busPlate,
            "yearsExperience" to yearsExperience,
            "onTimePct" to onTimePct,
            "active" to active,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@IgnoreExtraProperties
data class FirestoreFleetBus(
    @DocumentId val id: String = "",
    val plate: String = "",
    val driverUid: String = "",
    val driverName: String = "",
    val studentCount: Long = 0L,
    val occupancyCount: Long = 0L,
    val capacity: Long = 22L,
    val status: String = "On Time",
    val speed: Long = 0L,
    val lat: Double = -1.2921,
    val lng: Double = 36.8219,
    val fixAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "plate" to plate,
            "driverUid" to driverUid,
            "driverName" to driverName,
            "studentCount" to studentCount,
            "occupancyCount" to occupancyCount,
            "capacity" to capacity,
            "status" to status,
            "speed" to speed,
            "lat" to lat,
            "lng" to lng,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@IgnoreExtraProperties
data class FirestoreTransitReport(
    @DocumentId val id: String = "",
    val monthTag: String = "",
    val schoolName: String = "",
    val studentCount: Long = 0L,
    val paidCount: Long = 0L,
    val driverCount: Long = 0L,
    val csvContent: String = "",
    val createdByUid: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "monthTag" to monthTag,
        "schoolName" to schoolName,
        "studentCount" to studentCount,
        "paidCount" to paidCount,
        "driverCount" to driverCount,
        "csvContent" to csvContent,
        "createdByUid" to createdByUid,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

