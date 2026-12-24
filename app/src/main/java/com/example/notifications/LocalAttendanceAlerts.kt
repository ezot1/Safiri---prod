package com.example.notifications

import com.example.models.StudentStatus

// One instance per authenticated parent session, fed only server-confirmed rows.
// Never replay the initial roster, a newly assigned child or a previous session.
internal class LocalAttendanceAlerts {
    private var previous = emptyMap<String, StudentStatus>()

    fun update(current: Map<String, StudentStatus>, boarding: Boolean, dropOff: Boolean): Set<String> {
        val changed = current.filter { (id, status) ->
            id in previous && previous[id] != status && when (status) {
                StudentStatus.BOARDED -> boarding
                StudentStatus.DROPPED_OFF -> dropOff
                else -> false
            }
        }
        previous = current.toMap()
        return changed.keys
    }
}
