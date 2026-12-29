package com.example

import com.example.models.RouteEtaCalculator
import com.example.models.RouteStopPoint
import com.example.models.StopArrivalNotifier
import com.example.models.StopEtaEstimate
import com.example.models.StopProximityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteEtaCalculatorTest {

    private val kilimaniStop = RouteStopPoint(name = "Kilimani Stop", lat = -1.2921, lng = 36.7879, busPlate = "KDE 732X")

    @Test
    fun invalidCoordinatesReturnNull() {
        assertNull(RouteEtaCalculator.estimate("KDE 732X", 0.0, 0.0, 30, kilimaniStop))
        assertNull(RouteEtaCalculator.estimate("KDE 732X", 99.0, 36.8, 30, kilimaniStop))
    }

    @Test
    fun haversineAndProximityClassifyFarApproachingAndArriving() {
        val far = RouteEtaCalculator.estimate("KDE 732X", -1.2921, 36.8050, 24, kilimaniStop)
        assertNotNull(far)
        assertEquals(StopProximityState.FAR, far!!.proximity)
        assertTrue(far.distanceMeters in 1500..2200)
        assertTrue(far.etaMinutes >= 3)

        val approaching = RouteEtaCalculator.estimate("KDE 732X", -1.2921, 36.7910, 24, kilimaniStop)
        assertNotNull(approaching)
        assertEquals(StopProximityState.APPROACHING, approaching!!.proximity)
        assertTrue(approaching.formattedLabel().contains("Kilimani Stop"))

        val arriving = RouteEtaCalculator.estimate("KDE 732X", -1.2921, 36.7885, 10, kilimaniStop)
        assertNotNull(arriving)
        assertEquals(StopProximityState.ARRIVING, arriving!!.proximity)
        assertEquals(0, arriving.etaMinutes)
        assertEquals("Arriving at Kilimani Stop", arriving.formattedLabel())
    }

    @Test
    fun notifierDeduplicatesPerStageWithinCooldown() {
        val notifier = StopArrivalNotifier(cooldownMillis = 60_000L)
        val farEstimate = StopEtaEstimate("Kilimani Stop", "KDE 732X", 1200, 3, StopProximityState.FAR)
        val approachingEstimate = StopEtaEstimate("Kilimani Stop", "KDE 732X", 400, 1, StopProximityState.APPROACHING)
        val arrivingEstimate = StopEtaEstimate("Kilimani Stop", "KDE 732X", 80, 0, StopProximityState.ARRIVING)

        assertNull(notifier.evaluate(farEstimate, 1_000L))
        assertNotNull(notifier.evaluate(approachingEstimate, 2_000L))
        assertNull(notifier.evaluate(approachingEstimate, 30_000L))
        // Different stage (ARRIVING) still alerts immediately
        assertNotNull(notifier.evaluate(arrivingEstimate, 35_000L))
        // After cooldown expires, alert may fire again
        assertNotNull(notifier.evaluate(approachingEstimate, 65_000L))
    }
}
