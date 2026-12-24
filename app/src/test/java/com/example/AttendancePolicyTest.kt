package com.example

import com.example.models.StudentStatus
import com.example.models.allowsParentAttendance
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttendancePolicyTest {
    @Test fun parentCanReportAndEditAnAbsenceBeforeBoarding() {
        assertTrue(StudentStatus.NOT_BOARDED.allowsParentAttendance())
        assertTrue(StudentStatus.ABSENT.allowsParentAttendance())
    }

    @Test fun confirmedJourneyRequiresStaffReset() {
        assertFalse(StudentStatus.BOARDED.allowsParentAttendance())
        assertFalse(StudentStatus.DROPPED_OFF.allowsParentAttendance())
    }
}
