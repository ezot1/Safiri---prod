package com.example.components

import androidx.compose.ui.graphics.Color
import com.example.models.AlertSeverity
import com.example.models.BusAlert
import com.example.models.FleetBusItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripSafetyTest {
    private val now = 1_800_000_000_000L
    private val bus = FleetBusItem(
        "test", "TEST 1", "Driver", 1, 0, 22, "Active", Color.Blue,
        latitude = -1.28, longitude = 36.81, fixMillis = now
    )

    @Test fun onlyFreshMeasuredPositionsAppearOnMap() {
        assertTrue(bus.hasRecentFix(now))
        assertTrue(bus.hasRecentFix(now + 90_000))
        assertFalse(bus.hasRecentFix(now + 90_001))
        assertFalse(bus.hasRecentFix(now - 11_000))
        assertFalse(bus.copy(fixMillis = null).hasRecentFix(now))
        assertFalse(bus.copy(latitude = 0.0, longitude = 0.0).hasRecentFix(now))
        assertFalse(bus.copy(latitude = Double.NaN).hasRecentFix(now))
        assertFalse(bus.copy(longitude = 181.0).hasRecentFix(now))
    }

    @Test fun onlyOngoingDistressAlertsActivateSos() {
        val event = BusAlert("test", "EMERGENCY SOS TRIGGERED", "Test", "Now", AlertSeverity.DANGER, "Ongoing")
        assertTrue(event.isSos)
        assertTrue(event.copy(acknowledged = true).isSos)
        assertFalse(event.copy(status = "Resolved").isSos)
        assertFalse(event.copy(title = "SOS training").isSos)
        assertFalse(event.copy(severity = AlertSeverity.INFO).isSos)
    }
}
