package com.example.reporting

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.models.BusAlert
import com.example.models.DriverRosterItem
import com.example.models.FleetBusItem
import com.example.models.Student
import com.example.models.TransportFeeStatus
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object AdminReportingAndReach {

    fun normalizePhoneForWhatsAppDigits(phone: String): String? {
        val trimmed = phone.trim()
        if (trimmed.isEmpty()) return null
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length < 9 || digits.length > 15) return null

        return when {
            hasPlus -> digits
            digits.startsWith("254") && digits.length == 12 -> digits
            digits.startsWith("0") && digits.length == 10 -> "254${digits.drop(1)}"
            (digits.startsWith("7") || digits.startsWith("1")) && digits.length == 9 -> "254$digits"
            else -> digits
        }
    }

    fun normalizePhoneForSmsDial(phone: String): String? {
        val digits = normalizePhoneForWhatsAppDigits(phone) ?: return null
        return "+$digits"
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    fun buildWhatsAppUrl(phone: String, message: String): String? {
        val digits = normalizePhoneForWhatsAppDigits(phone) ?: return null
        val trimmedMessage = message.trim()
        return if (trimmedMessage.isEmpty()) {
            "https://wa.me/$digits"
        } else {
            "https://wa.me/$digits?text=${urlEncode(trimmedMessage)}"
        }
    }

    fun buildSmsUriString(phone: String, message: String): String? {
        val e164 = normalizePhoneForSmsDial(phone) ?: return null
        val trimmedMessage = message.trim()
        return if (trimmedMessage.isEmpty()) {
            "smsto:$e164"
        } else {
            "smsto:$e164?body=${urlEncode(trimmedMessage)}"
        }
    }

    fun buildQuickReachMessage(student: Student, schoolName: String): String {
        val schoolLabel = schoolName.trim().ifBlank { "Safiri School Transport" }
        val busLabel = student.assignedBusPlate.ifBlank { "Pending Assignment" }
        val statusLabel = student.status.name.replace('_', ' ').lowercase()
            .replaceFirstChar { it.uppercase() }
        return "Hello ${student.parentName}, update from $schoolLabel for ${student.name} " +
            "(Bus $busLabel, Stop: ${student.pickupStop}): Status is $statusLabel, " +
            "Transport fee eligibility: ${student.transportFeeStatus.label}."
    }

    fun launchWhatsAppReach(context: Context, phone: String, message: String): Boolean {
        val url = buildWhatsAppUrl(phone, message)
        if (url == null) {
            Toast.makeText(context, "Valid parent phone number missing.", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            Toast.makeText(context, "Unable to open WhatsApp on this device.", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun launchSmsReach(context: Context, phone: String, message: String): Boolean {
        val smsUri = buildSmsUriString(phone, message)
        if (smsUri == null) {
            Toast.makeText(context, "Valid parent phone number missing.", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse(smsUri)).apply {
                putExtra("sms_body", message)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            Toast.makeText(context, "No SMS app available on this device.", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun writeCsvToUri(context: Context, uri: Uri, csvContent: String): Result<Unit> {
        return try {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(csvContent.toByteArray(StandardCharsets.UTF_8))
                stream.flush()
            } ?: return Result.failure(IllegalStateException("Could not open export destination."))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Escapes a CSV cell using RFC 4180 quoting while neutralizing formula injection
     * payloads (cells starting with =, +, -, @, tab, or carriage return).
     */
    fun sanitizeCsvCell(raw: String?): String {
        val cleaned = (raw ?: "").replace("\r", " ").replace("\n", " ").trim()
        val firstNonSpace = cleaned.trimStart()
        val formulaSafe = if (
            firstNonSpace.startsWith("=") ||
            firstNonSpace.startsWith("+") ||
            firstNonSpace.startsWith("-") ||
            firstNonSpace.startsWith("@") ||
            cleaned.startsWith("\t")
        ) {
            "'$cleaned"
        } else {
            cleaned
        }

        val needsQuotes = formulaSafe.contains(',') ||
            formulaSafe.contains('"') ||
            formulaSafe.contains('\n') ||
            formulaSafe.contains('\r')
        return if (needsQuotes) {
            "\"${formulaSafe.replace("\"", "\"\"")}\""
        } else {
            formulaSafe
        }
    }

    private fun csvRow(vararg cells: Any?): String =
        cells.joinToString(",") { sanitizeCsvCell(it?.toString()) }

    fun generateAdminTransitCsvReport(
        schoolName: String,
        students: List<Student>,
        drivers: List<DriverRosterItem>,
        fleetBuses: List<FleetBusItem>,
        alerts: List<BusAlert>,
        generatedAtLabel: String
    ): String {
        val sb = StringBuilder()
        val effectiveSchool = schoolName.trim().ifBlank { "Safiri School Campus" }
        val paidCount = students.count { it.transportFeeStatus == TransportFeeStatus.PAID }
        val partialCount = students.count { it.transportFeeStatus == TransportFeeStatus.PARTIAL }
        val pendingCount = students.count { it.transportFeeStatus == TransportFeeStatus.PENDING }
        val suspendedCount = students.count { it.transportFeeStatus == TransportFeeStatus.SUSPENDED }

        sb.appendLine(csvRow("Safiri Monthly Transit Attendance & On-Time Report"))
        sb.appendLine(csvRow("School", effectiveSchool, "Generated At", generatedAtLabel))
        sb.appendLine(
            csvRow(
                "Total Students", students.size,
                "Paid Eligibility", paidCount,
                "Partial", partialCount,
                "Pending", pendingCount,
                "Suspended", suspendedCount
            )
        )
        sb.appendLine()

        sb.appendLine(csvRow("SECTION 1: STUDENT ATTENDANCE & TRANSPORT FEE ELIGIBILITY"))
        sb.appendLine(
            csvRow(
                "Student ID",
                "Student Name",
                "Class Grade",
                "Parent Name",
                "Parent Phone",
                "Parent Email",
                "Assigned Bus",
                "Driver Name",
                "Pickup Stop",
                "Dropoff Stop",
                "Attendance Status",
                "Boarded Time",
                "Transport Fee Status",
                "Absent Reason",
                "Parent Note"
            )
        )
        students.forEach { st ->
            sb.appendLine(
                csvRow(
                    st.id,
                    st.name,
                    st.classGrade,
                    st.parentName,
                    st.parentPhone,
                    st.parentEmail,
                    st.assignedBusPlate.ifBlank { "UNASSIGNED" },
                    st.assignedDriverName.ifBlank { "UNASSIGNED" },
                    st.pickupStop,
                    st.dropoffStop,
                    st.status.name,
                    st.boardedTime ?: "",
                    st.transportFeeStatus.name,
                    st.absentReason ?: "",
                    st.parentNote ?: ""
                )
            )
        }
        sb.appendLine()

        sb.appendLine(csvRow("SECTION 2: DRIVER ON-TIME PERFORMANCE"))
        sb.appendLine(
            csvRow(
                "Driver ID",
                "Driver Name",
                "Assigned Bus",
                "Years Experience",
                "On-Time Performance (%)",
                "Fleet Status",
                "Occupancy",
                "Capacity"
            )
        )
        drivers.forEach { drv ->
            val matchingBus = fleetBuses.find {
                it.plate.equals(drv.busPlate, ignoreCase = true) ||
                    it.driverName.equals(drv.name, ignoreCase = true)
            }
            sb.appendLine(
                csvRow(
                    drv.id,
                    drv.name,
                    drv.busPlate,
                    drv.yearsExperience,
                    drv.onTimePct,
                    matchingBus?.status ?: "Scheduled",
                    matchingBus?.occupancyCount ?: 0,
                    matchingBus?.capacity ?: 22
                )
            )
        }
        sb.appendLine()

        sb.appendLine(csvRow("SECTION 3: SAFETY & DELAY ALERTS"))
        sb.appendLine(csvRow("Alert ID", "Severity", "Status", "Title", "Detail", "Timestamp"))
        alerts.forEach { alert ->
            sb.appendLine(
                csvRow(
                    alert.id,
                    alert.severity.name,
                    alert.status,
                    alert.title,
                    alert.detail,
                    alert.timestamp
                )
            )
        }

        return sb.toString()
    }
}
