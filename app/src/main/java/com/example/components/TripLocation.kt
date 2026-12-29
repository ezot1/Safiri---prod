package com.example.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.BuildConfig
import com.example.hasPlayServices
import com.example.models.FleetBusItem
import com.example.models.RouteEtaCalculator
import com.example.models.RouteStopPoint
import com.example.models.StopProximityState
import com.example.ui.theme.*
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MarkerOptions
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

internal fun FleetBusItem.hasRecentFix(now: Long): Boolean {
    val fix = fixMillis ?: return false
    return now - fix in -10_000L..90_000L && latitude in -90.0..90.0 &&
        longitude in -180.0..180.0 && (latitude != 0.0 || longitude != 0.0)
}

internal fun FleetBusItem.mapUri(now: Long): String? {
    if (!hasRecentFix(now)) return null
    // Only the numeric point is passed to a map chosen by the user.
    val point = "%.6f,%.6f".format(java.util.Locale.ROOT, latitude, longitude)
    return "geo:$point?q=$point"
}

@Composable
fun TripLocation(
    buses: List<FleetBusItem>,
    modifier: Modifier = Modifier,
    stops: List<RouteStopPoint> = emptyList(),
    targetStop: RouteStopPoint? = null
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(5_000L)
        }
    }
    val context = LocalContext.current
    val googleMap = remember(context) {
        context.hasPlayServices() && BuildConfig.GOOGLE_MAPS_API_KEY.isNotBlank()
    }
    val recent = buses.filter { it.hasRecentFix(now) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (recent.isNotEmpty() && googleMap) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(12.dp)),
                factory = { ctx ->
                    MapView(ctx).apply {
                        onCreate(Bundle())
                        onStart()
                        onResume()
                    }
                },
                onReset = null,
                onRelease = { view -> view.onPause(); view.onStop(); view.onDestroy() },
                update = { view ->
                    view.getMapAsync { map ->
                        map.clear()
                        val points = recent.map { bus ->
                            val point = LatLng(bus.latitude, bus.longitude)
                            map.addMarker(MarkerOptions().position(point).title(bus.plate))
                            point
                        }.distinct()
                        val stopPoints = stops.map { stop ->
                            val point = LatLng(stop.lat, stop.lng)
                            map.addMarker(MarkerOptions().position(point).title(stop.name))
                            point
                        }
                        val allPoints = (points + stopPoints).distinct()
                        if (allPoints.size == 1) {
                            map.moveCamera(CameraUpdateFactory.newLatLngZoom(allPoints.first(), 15f))
                        } else if (allPoints.isNotEmpty()) {
                            val bounds = LatLngBounds.builder()
                            allPoints.forEach { bounds.include(it) }
                            view.post {
                                if (view.width > 100 && view.height > 100) {
                                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), 40))
                                }
                            }
                        }
                    }
                }
            )
        } else if (recent.isNotEmpty()) {
            OsmTripMap(
                buses = recent,
                stops = stops,
                modifier = Modifier.testTag("osm_trip_map")
            )
            Text(
                text = "Map powered by OpenStreetMap (Google Maps unavailable)",
                color = TextTertiaryColor,
                fontSize = 11.sp
            )
        }

        if (buses.isEmpty()) Text("Waiting for a verified bus location.", color = TextPrimaryColor)
        for (bus in buses) {
            val stamp = bus.fixMillis?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(it)) }
            val label = when {
                stamp == null -> "Waiting for GPS"
                !bus.hasRecentFix(now) -> "GPS unavailable • Last update $stamp"
                else -> "GPS updated $stamp • %.5f, %.5f".format(bus.latitude, bus.longitude)
            }
            val eta = if (bus.hasRecentFix(now) && targetStop != null) {
                RouteEtaCalculator.estimate(bus.plate, bus.latitude, bus.longitude, bus.speed, targetStop)
            } else null

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(bus.plate + " • " + label, color = TextPrimaryColor, fontSize = 12.sp)
                if (eta != null) {
                    val badgeColor = when (eta.proximity) {
                        StopProximityState.ARRIVING -> GreenAccent
                        StopProximityState.APPROACHING -> AmberAccent
                        StopProximityState.FAR -> AccentBlue
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("live_eta_badge")
                    ) {
                        Text(
                            text = eta.formattedLabel(),
                            color = badgeColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                if (!googleMap && bus.hasRecentFix(now)) {
                    TextButton(
                        onClick = {
                            val uri = bus.mapUri(System.currentTimeMillis()) ?: return@TextButton
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "No map app found. Use the coordinates above.", Toast.LENGTH_LONG).show()
                            } catch (_: SecurityException) {
                                Toast.makeText(context, "Maps unavailable. Use the coordinates above.", Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Open bus location in your maps app", color = AccentBlue)
                    }
                }
            }
        }
    }
}
