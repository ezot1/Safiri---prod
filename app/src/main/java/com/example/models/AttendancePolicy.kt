package com.example.models

// School staff reset the roster before the next trip.
internal fun StudentStatus.allowsParentAttendance(): Boolean =
    this == StudentStatus.NOT_BOARDED || this == StudentStatus.ABSENT
