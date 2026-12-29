package com.example.components

import android.annotation.SuppressLint
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.models.FleetBusItem
import com.example.models.RouteStopPoint
import com.example.ui.theme.BorderColor
import java.util.Locale

private fun escapeJsText(raw: String): String =
    raw.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\"", "\\\"")
        .replace("<", "")
        .replace(">", "")
        .replace("\n", " ")
        .replace("\r", " ")
        .take(64)

private fun buildOsmHtml(
    buses: List<FleetBusItem>,
    stops: List<RouteStopPoint>
): String {
    val busPointsJs = buses.joinToString(",") { bus ->
        val lat = "%.6f".format(Locale.ROOT, bus.latitude)
        val lng = "%.6f".format(Locale.ROOT, bus.longitude)
        val label = escapeJsText(bus.plate)
        "{lat:$lat,lng:$lng,label:'$label'}"
    }
    val stopPointsJs = stops.sortedBy { it.order }.joinToString(",") { stop ->
        val lat = "%.6f".format(Locale.ROOT, stop.lat)
        val lng = "%.6f".format(Locale.ROOT, stop.lng)
        val label = escapeJsText(stop.name)
        "{lat:$lat,lng:$lng,label:'$label'}"
    }
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
          <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
          <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
          <style>
            html, body, #map { margin: 0; padding: 0; width: 100%; height: 100%; background: #0f172a; }
            .bus-dot { width: 16px; height: 16px; border-radius: 50%; background: #38bdf8; border: 3px solid #ffffff; box-shadow: 0 0 10px rgba(56,189,248,0.8); }
            .stop-dot { width: 11px; height: 11px; border-radius: 50%; background: #22c55e; border: 2px solid #0f172a; }
          </style>
        </head>
        <body>
          <div id="map"></div>
          <script>
            var map = L.map('map', { zoomControl: false, attributionControl: true });
            L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
              maxZoom: 19,
              attribution: '&copy; OpenStreetMap'
            }).addTo(map);
            var busLayer = L.layerGroup().addTo(map);
            var stopLayer = L.layerGroup().addTo(map);
            var routeLine = L.polyline([], { color: '#38bdf8', weight: 3, opacity: 0.75, dashArray: '6,6' }).addTo(map);

            function renderScene(buses, stops) {
              busLayer.clearLayers();
              stopLayer.clearLayers();
              var bounds = [];
              var lineCoords = [];
              stops.forEach(function(s) {
                var icon = L.divIcon({ className: 'stop-dot', iconSize: [11, 11] });
                L.marker([s.lat, s.lng], { icon: icon }).bindTooltip(s.label).addTo(stopLayer);
                bounds.push([s.lat, s.lng]);
                lineCoords.push([s.lat, s.lng]);
              });
              routeLine.setLatLngs(lineCoords);
              buses.forEach(function(b) {
                var icon = L.divIcon({ className: 'bus-dot', iconSize: [16, 16] });
                L.marker([b.lat, b.lng], { icon: icon }).bindTooltip(b.label, { permanent: true, direction: 'top', offset: [0, -8] }).addTo(busLayer);
                bounds.push([b.lat, b.lng]);
              });
              if (bounds.length === 1) {
                map.setView(bounds[0], 15);
              } else if (bounds.length > 1) {
                map.fitBounds(bounds, { padding: [26, 26], maxZoom: 16 });
              }
            }
            renderScene([$busPointsJs], [$stopPointsJs]);
          </script>
        </body>
        </html>
    """.trimIndent()
}

/**
 * OpenStreetMap fallback rendered in a hardened WebView using Leaflet 1.9.4
 * whenever Google Play Services or a Google Maps API key is unavailable.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OsmTripMap(
    buses: List<FleetBusItem>,
    stops: List<RouteStopPoint> = emptyList(),
    modifier: Modifier = Modifier
) {
    val htmlKey = remember(buses, stops) {
        buses.joinToString("|") { "${it.plate}:${it.latitude}:${it.longitude}" } +
            "#" + stops.joinToString("|") { "${it.name}:${it.lat}:${it.lng}" }
    }
    val initialHtml = remember { buildOsmHtml(buses, stops) }

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, BorderColor, RoundedCornerShape(12.dp)),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                tag = htmlKey
                loadDataWithBaseURL("https://openstreetmap.org", initialHtml, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            if (webView.tag != htmlKey) {
                webView.tag = htmlKey
                val busJs = buses.joinToString(",") { bus ->
                    val lat = "%.6f".format(Locale.ROOT, bus.latitude)
                    val lng = "%.6f".format(Locale.ROOT, bus.longitude)
                    "{lat:$lat,lng:$lng,label:'${escapeJsText(bus.plate)}'}"
                }
                val stopJs = stops.sortedBy { it.order }.joinToString(",") { stop ->
                    val lat = "%.6f".format(Locale.ROOT, stop.lat)
                    val lng = "%.6f".format(Locale.ROOT, stop.lng)
                    "{lat:$lat,lng:$lng,label:'${escapeJsText(stop.name)}'}"
                }
                webView.evaluateJavascript("if (window.renderScene) renderScene([$busJs], [$stopJs]);", null)
            }
        },
        onRelease = { webView ->
            webView.stopLoading()
            webView.destroy()
        }
    )
}
