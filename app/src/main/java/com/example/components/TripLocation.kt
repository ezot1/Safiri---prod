package com.example.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import com.example.hasPlayServices
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.BuildConfig
import com.example.models.FleetBusItem
import com.example.ui.theme.TextPrimaryColor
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
fun TripLocation(buses: List<FleetBusItem>, modifier: Modifier = Modifier) {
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
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (recent.isNotEmpty() && googleMap) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(210.dp),
                factory = { context ->
                    MapView(context).apply {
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
                        if (points.size == 1) {
                            map.moveCamera(CameraUpdateFactory.newLatLngZoom(points.first(), 15f))
                        } else if (points.isNotEmpty()) {
                            val bounds = LatLngBounds.builder()
                            points.forEach { bounds.include(it) }
                            view.post {
                                if (view.width > 100 && view.height > 100) {
                                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), 40))
                                }
                            }
                        }
                    }
                }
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
            Text(bus.plate + " • " + label, color = TextPrimaryColor)
            if (!googleMap && bus.hasRecentFix(now)) {
                TextButton(onClick = {
                    val uri = bus.mapUri(System.currentTimeMillis()) ?: return@TextButton
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "No map app found. Use the coordinates above.", Toast.LENGTH_LONG).show()
                    } catch (_: SecurityException) {
                        Toast.makeText(context, "Maps unavailable. Use the coordinates above.", Toast.LENGTH_LONG).show()
                    }
                }) {
                    Text("Open bus location in your maps app")
                }
            }
        }
    }
}
