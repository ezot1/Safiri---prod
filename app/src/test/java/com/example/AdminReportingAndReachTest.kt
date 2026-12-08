package com.example

import com.example.models.AlertSeverity
import com.example.models.BusAlert
import com.example.models.DriverRosterItem
import com.example.models.FleetBusItem
import com.example.models.Student
import com.example.models.StudentStatus
import com.example.models.TransportFeeStatus
import com.example.reporting.AdminReportingAndReach
import com.example.ui.theme.DefaultAccentBlue
import com.example.ui.theme.DefaultGreenAccent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminReportingAndReachTest {

    @Test
    fun `phone normalization handles Kenyan local and international formats`() {
        assertEquals("254712345678", AdminReportingAndReach.normalizePhoneForWhatsAppDigits("0712 345 678"))
        assertEquals("254112345678", AdminReportingAndReach.normalizePhoneForWhatsAppDigits("0112345678"))
        assertEquals("254712345678", AdminReportingAndReach.normalizePhoneForWhatsAppDigits("712345678"))
        assertEquals("254712345678", AdminReportingAndReach.normalizePhoneForWhatsAppDigits("+254712345678"))
        assertEquals("+254712345678", AdminReportingAndReach.normalizePhoneForSmsDial("0712345678"))
        assertNull(AdminReportingAndReach.normalizePhoneForWhatsAppDigits("123"))
    }

    @Test
    fun `whatsapp and sms deep links encode phone and message without exposing bad schemes`() {
        val waUrl = AdminReportingAndReach.buildWhatsAppUrl(
            phone = "0712345678",
            message = "Hello Alice, Brian boarded bus KDE 732X."
        )
        assertTrue(waUrl != null && waUrl.startsWith("https://wa.me/254712345678?text="))
        assertTrue(waUrl!!.contains("KDE%20732X"))

        val smsUri = AdminReportingAndReach.buildSmsUriString(
            phone = "0712345678",
            message = "Bus arriving in 5 mins"
        )
        assertTrue(smsUri != null && smsUri.startsWith("smsto:+254712345678?body="))
        assertTrue(smsUri!!.contains("Bus%20arriving%20in%205%20mins"))
    }

    @Test
    fun `csv sanitization neutralizes formula injection and escapes commas and quotes`() {
        assertEquals("'=SUM(A1:A5)", AdminReportingAndReach.sanitizeCsvCell("=SUM(A1:A5)"))
        assertEquals("'+254712345678", AdminReportingAndReach.sanitizeCsvCell("+254712345678"))
        assertEquals("'-100", AdminReportingAndReach.sanitizeCsvCell("-100"))
        assertEquals("'@cmd|' /C calc'!A0", AdminReportingAndReach.sanitizeCsvCell("@cmd|' /C calc'!A0"))
        assertEquals("\"Kilimani, Block \"\"A\"\"\"", AdminReportingAndReach.sanitizeCsvCell("Kilimani, Block \"A\""))
    }

    @Test
    fun `monthly transit csv report includes student fees, attendance, driver on-time metrics, and alerts`() {
        val students = listOf(
            Student(
                id = "st_1",
                name = "Brian Kamau",
                initials = "BK",
                avatarColor = DefaultAccentBlue,
                parentName = "Alice Kamau",
                parentEmail = "alice@safiri.co.ke",
                parentPhone = "+254712345678",
                assignedBusPlate = "KDE 732X",
                assignedDriverName = "Erick Mwangi",
                pickupStop = "Kilimani Gate",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.BOARDED,
                boardedTime = "7:14 AM",
                classGrade = "Grade 4",
                transportFeeStatus = TransportFeeStatus.PAID
            ),
            Student(
                id = "st_2",
                name = "=HYPERLINK(\"http://bad.example\",\"Evil\")",
                initials = "EV",
                avatarColor = DefaultAccentBlue,
                parentName = "Bob Njoroge",
                parentEmail = "bob@safiri.co.ke",
                parentPhone = "0722000111",
                assignedBusPlate = "KDE 119A",
                assignedDriverName = "John Kiprop",
                pickupStop = "Westlands",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.ABSENT,
                absentReason = "Flu",
                transportFeeStatus = TransportFeeStatus.SUSPENDED
            )
        )
        val drivers = listOf(
            DriverRosterItem(
                id = "drv_1",
                name = "Erick Mwangi",
                initials = "EM",
                avatarColor = DefaultGreenAccent,
                busPlate = "KDE 732X",
                yearsExperience = 6,
                performanceProgress = 0.96f,
                onTimePct = 96
            )
        )
        val buses = listOf(
            FleetBusItem(
                id = "bus_1",
                plate = "KDE 732X",
                driverName = "Erick Mwangi",
                studentCount = 18,
                occupancyCount = 14,
                capacity = 22,
                status = "On Time",
                statusColor = DefaultGreenAccent
            )
        )
        val alerts = listOf(
            BusAlert(
                id = "al_1",
                title = "Rain Delay",
                detail = "10 min traffic on Ngong Rd",
                timestamp = "Ongoing • Live",
                severity = AlertSeverity.WARNING,
                status = "Ongoing"
            )
        )

        val csv = AdminReportingAndReach.generateAdminTransitCsvReport(
            schoolName = "St. Mary's Academy",
            students = students,
            drivers = drivers,
            fleetBuses = buses,
            alerts = alerts,
            generatedAtLabel = "2026-12-08 10:20"
        )

        assertTrue(csv.contains("Safiri Monthly Transit Attendance & On-Time Report"))
        assertTrue(csv.contains("St. Mary's Academy"))
        assertTrue(csv.contains("Total Students,2,Paid Eligibility,1,Partial,0,Pending,0,Suspended,1"))
        assertTrue(csv.contains("Brian Kamau,Grade 4,Alice Kamau,'+254712345678"))
        assertTrue(csv.contains("PAID"))
        assertTrue(csv.contains("SUSPENDED"))
        assertTrue(csv.contains("'=HYPERLINK("))
        assertFalse(csv.contains(",=HYPERLINK("))
        assertTrue(csv.contains("Erick Mwangi,KDE 732X,6,96,On Time,14,22"))
        assertTrue(csv.contains("Rain Delay,10 min traffic on Ngong Rd"))
    }
}
