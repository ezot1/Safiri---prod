package com.example.models

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class StopProximityState {
    FAR,
    APPROACHING,
    ARRIVING
}

data class RouteStopPoint(
    val name: String,
    val lat: Double,
    val lng: Double,
    val busPlate: String = "",
    val order: Int = 0
)

data class StopEtaEstimate(
    val stopName: String,
    val busPlate: String,
    val distanceMeters: Int,
    val etaMinutes: Int,
    val proximity: StopProximityState
) {
    fun formattedLabel(): String = when (proximity) {
        StopProximityState.ARRIVING -> "Arriving at $stopName"
        StopProximityState.APPROACHING -> {
            val km = formatDistance(distanceMeters)
            "~$etaMinutes min to $stopName • $km"
        }
        StopProximityState.FAR -> {
            val km = formatDistance(distanceMeters)
            "~$etaMinutes min away • $km"
        }
    }

    companion object {
        fun formatDistance(meters: Int): String = when {
            meters < 1000 -> "${meters}m"
            else -> {
                val km = meters / 1000.0
                if (km >= 10.0) "${km.roundToInt()} km"
                else "%.1f km".format(java.util.Locale.ROOT, km)
            }
        }
    }
}

data class StopArrivalAlert(
    val busPlate: String,
    val stopName: String,
    val proximity: StopProximityState,
    val etaMinutes: Int,
    val distanceMeters: Int
)

object RouteEtaCalculator {
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    const val APPROACHING_THRESHOLD_METERS = 500
    const val ARRIVING_THRESHOLD_METERS = 150
    private const val DEFAULT_URBAN_SPEED_KMH = 24.0
    private const val MIN_MOVING_SPEED_MPS = 2.0

    fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat in -90.0..90.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_METERS * c
    }

    fun estimateEtaMinutes(
        distanceMeters: Double,
        speedKmh: Int = 0,
        defaultSpeedKmh: Double = DEFAULT_URBAN_SPEED_KMH
    ): Int {
        if (distanceMeters <= ARRIVING_THRESHOLD_METERS) return 0
        val effectiveSpeedMps = if (speedKmh >= 8) {
            (speedKmh / 3.6).coerceAtLeast(MIN_MOVING_SPEED_MPS)
        } else {
            (defaultSpeedKmh / 3.6).coerceAtLeast(MIN_MOVING_SPEED_MPS)
        }
        return ceil((distanceMeters / effectiveSpeedMps) / 60.0).toInt().coerceAtLeast(1)
    }

    fun classifyProximity(distanceMeters: Int): StopProximityState = when {
        distanceMeters <= ARRIVING_THRESHOLD_METERS -> StopProximityState.ARRIVING
        distanceMeters <= APPROACHING_THRESHOLD_METERS -> StopProximityState.APPROACHING
        else -> StopProximityState.FAR
    }

    fun estimate(
        busPlate: String,
        busLat: Double,
        busLng: Double,
        speedKmh: Int,
        stop: RouteStopPoint
    ): StopEtaEstimate? {
        if (!isValidCoordinate(busLat, busLng) || !isValidCoordinate(stop.lat, stop.lng)) return null
        val meters = distanceMeters(busLat, busLng, stop.lat, stop.lng).roundToInt()
        return StopEtaEstimate(
            stopName = stop.name,
            busPlate = busPlate,
            distanceMeters = meters,
            etaMinutes = estimateEtaMinutes(meters.toDouble(), speedKmh),
            proximity = classifyProximity(meters)
        )
    }
}

/**
 * Deduplicates stop-arrival alerts so parents receive one alert per proximity
 * stage per cooldown window instead of spamming on every GPS tick.
 */
class StopArrivalNotifier(
    private val cooldownMillis: Long = 10 * 60_000L
) {
    private val lastSentAt = mutableMapOf<String, Long>()

    fun evaluate(estimate: StopEtaEstimate, nowMillis: Long): StopArrivalAlert? {
        if (estimate.proximity == StopProximityState.FAR) return null
        val key = "${estimate.busPlate.uppercase()}|${estimate.stopName.lowercase()}|${estimate.proximity.name}"
        val previous = lastSentAt[key]
        if (previous != null && nowMillis - previous < cooldownMillis) return null
        lastSentAt[key] = nowMillis
        return StopArrivalAlert(
            busPlate = estimate.busPlate,
            stopName = estimate.stopName,
            proximity = estimate.proximity,
            etaMinutes = estimate.etaMinutes,
            distanceMeters = estimate.distanceMeters
        )
    }

    fun reset() {
        lastSentAt.clear()
    }
}
