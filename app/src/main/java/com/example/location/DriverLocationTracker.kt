package com.example.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import com.example.hasPlayServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import java.util.concurrent.atomic.AtomicLong
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object DriverLocationTracker {

    private const val UPDATE_INTERVAL_MS = 5000L
    private const val MIN_UPDATE_INTERVAL_MS = 3000L
    private val _latestLocation = MutableStateFlow<Location?>(null)
    val latestLocation: StateFlow<Location?> = _latestLocation.asStateFlow()
    private val _trackingError = MutableStateFlow<String?>(null)
    val trackingError: StateFlow<String?> = _trackingError.asStateFlow()

    // Nairobi Shuttle Corridor endpoints (Kawangware Stop -> Upper Hill Junction)
    private const val ROUTE_START_LAT = -1.2825
    private const val ROUTE_START_LNG = 36.7450
    private const val ROUTE_END_LAT = -1.2985
    private const val ROUTE_END_LNG = 36.8125
    private const val TOTAL_ROUTE_KM = 7.7

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun publishLocation(location: Location) {
        _trackingError.value = null
        _latestLocation.value = location
    }

    fun publishTrackingError(message: String) {
        _latestLocation.value = null
        _trackingError.value = message
    }

    fun clearTrackingError() {
        _trackingError.value = null
    }

    fun clearPublishedLocation() {
        _latestLocation.value = null
    }

    fun locationUpdates(context: Context): Flow<Location> {
        val app = context.applicationContext
        if (!app.hasPlayServices()) return platformUpdates(app)
        return fusedUpdates(app).catch { failure ->
            if (failure is CancellationException || failure is SecurityException) throw failure
            emitAll(platformUpdates(app))
        }
    }

    // Use Android's built-in location providers on phones without a working
    // fused provider. Only observe live fixes during the driver-started service.
    @SuppressLint("MissingPermission")
    internal fun platformUpdates(context: Context): Flow<Location> = callbackFlow {
        if (!hasLocationPermission(context)) {
            close(SecurityException("Allow location access to start GPS sharing."))
            return@callbackFlow
        }
        val manager = context.getSystemService(LocationManager::class.java)
        if (manager == null) {
            close(IllegalStateException("Location services are unavailable on this device."))
            return@callbackFlow
        }
        val precise = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val gps = LocationManager.GPS_PROVIDER
        val network = LocationManager.NETWORK_PROVIDER
        val enabled = manager.getProviders(true)
        val providers = listOf(gps, network).filter { it in enabled && (it != gps || precise) }
        val lastFix = AtomicLong(SystemClock.elapsedRealtime())
        val listener = object : LocationListener {
            private var lastGpsNanos = 0L

            override fun onLocationChanged(location: Location) {
                val time = location.elapsedRealtimeNanos
                if ((SystemClock.elapsedRealtimeNanos() - time) !in 0L..30_000_000_000L) return
                if (!location.hasAccuracy() || location.accuracy !in 0f..150f) return
                if (location.provider == gps) lastGpsNanos = time
                else if (lastGpsNanos != 0L && time - lastGpsNanos < 15_000_000_000L) return
                lastFix.set(SystemClock.elapsedRealtime())
                trySend(location)
            }

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) {
                if (providers.none { manager.isProviderEnabled(it) }) {
                    close(IllegalStateException("Turn on device location and restart GPS sharing."))
                }
            }

            @Deprecated("Required on older Android versions")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }

        var registered = false
        for (provider in providers) {
            try {
                manager.requestLocationUpdates(provider, UPDATE_INTERVAL_MS, 0f, listener, Looper.getMainLooper())
                registered = true
            } catch (_: SecurityException) {
                // Another provider may still be permitted.
            } catch (_: IllegalArgumentException) {
                // Provider unavailable or removed while the service was starting.
            }
        }
        if (!registered) {
            close(IllegalStateException("Turn on device location and allow precise location for Safiri."))
            return@callbackFlow
        }
        val watchdog = launch {
            while (true) {
                delay(10_000L)
                if (SystemClock.elapsedRealtime() - lastFix.get() >= 60_000L) {
                    close(IllegalStateException("No accurate GPS fix. Check precise location and restart GPS outside."))
                    break
                }
            }
        }
        awaitClose {
            watchdog.cancel()
            manager.removeUpdates(listener)
        }
    }

    @SuppressLint("MissingPermission")
    private fun fusedUpdates(context: Context): Flow<Location> = callbackFlow {
        val appContext = context.applicationContext
        if (!hasLocationPermission(appContext)) {
            close(SecurityException("Location permission not granted"))
            return@callbackFlow
        }

        val client = LocationServices.getFusedLocationProviderClient(appContext)
        val request = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            UPDATE_INTERVAL_MS
        )
            .setMinUpdateIntervalMillis(MIN_UPDATE_INTERVAL_MS)
            .setMinUpdateDistanceMeters(0f)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(it) }
            }
        }

        client.lastLocation.addOnSuccessListener { last ->
            if (last != null) {
                trySend(last)
            }
        }

        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            .addOnFailureListener { e -> close(e) }

        awaitClose {
            client.removeLocationUpdates(callback)
        }
    }

    fun computeRouteProgress(lat: Double, lng: Double): Float {
        val dx = ROUTE_END_LNG - ROUTE_START_LNG
        val dy = ROUTE_END_LAT - ROUTE_START_LAT
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 0.0) return 0f
        val proj = ((lng - ROUTE_START_LNG) * dx + (lat - ROUTE_START_LAT) * dy) / lenSq
        return proj.toFloat().coerceIn(0f, 1f)
    }

    fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    fun estimateRemainingDistanceKm(progress: Float): Float {
        val remaining = (1f - progress.coerceIn(0f, 1f)) * TOTAL_ROUTE_KM
        return (kotlin.math.round(remaining * 10.0) / 10.0).toFloat()
    }
}
