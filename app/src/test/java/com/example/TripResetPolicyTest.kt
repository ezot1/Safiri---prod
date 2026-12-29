package com.example

import com.example.models.Student
import com.example.models.StudentStatus
import com.example.models.TripResetPolicy
import com.example.models.TripSession
import com.example.models.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripResetPolicyTest {

    private val sampleStudents = listOf(
        Student(id = "s1", name = "A", initials = "A", assignedBusPlate = "KDE 732X", status = StudentStatus.BOARDED),
        Student(id = "s2", name = "B", initials = "B", assignedBusPlate = "KDE 732X", status = StudentStatus.DROPPED_OFF),
        Student(id = "s3", name = "C", initials = "C", assignedBusPlate = "KDE 732X", status = StudentStatus.ABSENT),
        Student(id = "s4", name = "D", initials = "D", assignedBusPlate = "KDE 119A", status = StudentStatus.BOARDED),
        Student(id = "s5", name = "E", initials = "E", assignedBusPlate = "KDE 732X", status = StudentStatus.NOT_BOARDED)
    )

    @Test
    fun adminResetIncludesBoardedAndDroppedOffAndOptionalAbsent() {
        val withoutAbsent = TripResetPolicy.eligibleStudents(
            students = sampleStudents,
            role = UserRole.ADMIN,
            driverBusPlate = "",
            includeAbsent = false
        )
        assertEquals(listOf("s1", "s2", "s4"), withoutAbsent.map { it.id })

        val withAbsent = TripResetPolicy.eligibleStudents(
            students = sampleStudents,
            role = UserRole.ADMIN,
            driverBusPlate = "",
            includeAbsent = true
        )
        assertEquals(listOf("s1", "s2", "s3", "s4"), withAbsent.map { it.id })
    }

    @Test
    fun driverResetScopesStrictlyToOwnBusAndNeverClearsAbsent() {
        val driverTargets = TripResetPolicy.eligibleStudents(
            students = sampleStudents,
            role = UserRole.DRIVER,
            driverBusPlate = "kde 732x",
            includeAbsent = true
        )
        assertEquals(listOf("s1", "s2"), driverTargets.map { it.id })

        val unassignedDriver = TripResetPolicy.eligibleStudents(
            students = sampleStudents,
            role = UserRole.DRIVER,
            driverBusPlate = "",
            includeAbsent = false
        )
        assertTrue(unassignedDriver.isEmpty())
    }

    @Test
    fun parentCanNeverResetRoster() {
        val targets = TripResetPolicy.eligibleStudents(
            students = sampleStudents,
            role = UserRole.PARENT,
            driverBusPlate = "KDE 732X",
            includeAbsent = true
        )
        assertTrue(targets.isEmpty())
    }

    @Test
    fun buildResetFieldsMatchesFirestoreRolePermissions() {
        val driverMap = TripResetPolicy.buildResetFields(isAdmin = false, serverTimestampValue = "TS")
        assertEquals("NOT_BOARDED", driverMap["status"])
        assertEquals("", driverMap["boardedTime"])
        assertEquals("TS", driverMap["updatedAt"])
        assertFalse(driverMap.containsKey("absentReason"))

        val adminMap = TripResetPolicy.buildResetFields(isAdmin = true, serverTimestampValue = "TS")
        assertEquals("", adminMap["absentReason"])
    }

    @Test
    fun tripSessionSummaryFormatsCleanly() {
        assertEquals(
            "Reset 3 students on fleet roster for Morning Pickup.",
            TripSession.MORNING.summaryMessage(3, "fleet roster")
        )
        assertEquals(
            "Reset 1 student on Bus KDE 732X for Afternoon Drop-off.",
            TripSession.AFTERNOON.summaryMessage(1, "Bus KDE 732X")
        )
        assertEquals(
            "No students needed resetting for Morning Pickup.",
            TripSession.MORNING.summaryMessage(0, "fleet roster")
        )
    }
}
