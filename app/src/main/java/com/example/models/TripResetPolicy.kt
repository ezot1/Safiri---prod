package com.example.models

enum class TripSession(val label: String, val shortLabel: String) {
    MORNING("Morning Pickup", "Morning"),
    AFTERNOON("Afternoon Drop-off", "Afternoon");

    fun summaryMessage(count: Int, scopeLabel: String): String = when {
        count <= 0 -> "No students needed resetting for $label."
        else -> "Reset $count ${if (count == 1) "student" else "students"} on $scopeLabel for $label."
    }
}

object TripResetPolicy {

    /**
     * Returns true when a student's status should be reset back to NOT_BOARDED
     * at the start of a morning or afternoon trip session.
     */
    fun shouldReset(status: StudentStatus, includeAbsent: Boolean): Boolean = when (status) {
        StudentStatus.BOARDED, StudentStatus.DROPPED_OFF -> true
        StudentStatus.ABSENT -> includeAbsent
        StudentStatus.NOT_BOARDED -> false
    }

    /**
     * Filters the target students allowed for reset by role and optional bus plate.
     */
    fun eligibleStudents(
        students: List<Student>,
        role: UserRole,
        driverBusPlate: String,
        includeAbsent: Boolean
    ): List<Student> {
        return when (role) {
            UserRole.ADMIN -> students.filter { shouldReset(it.status, includeAbsent) }
            UserRole.DRIVER -> {
                if (driverBusPlate.isBlank()) emptyList()
                else students.filter {
                    it.assignedBusPlate.equals(driverBusPlate, ignoreCase = true) &&
                        shouldReset(it.status, includeAbsent = false)
                }
            }
            UserRole.PARENT -> emptyList()
        }
    }

    /**
     * Builds the rule-compliant field update map for an admin or driver reset.
     * Admin may clear absentReason; drivers only touch status, boardedTime, and updatedAt.
     */
    fun buildResetFields(isAdmin: Boolean, serverTimestampValue: Any): Map<String, Any> {
        val fields = mutableMapOf<String, Any>(
            "status" to StudentStatus.NOT_BOARDED.name,
            "boardedTime" to "",
            "updatedAt" to serverTimestampValue
        )
        if (isAdmin) {
            fields["absentReason"] = ""
        }
        return fields
    }
}
