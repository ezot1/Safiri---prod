package com.example.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.components.*
import com.example.location.DriverLocationTracker
import com.example.models.InterportalMessage
import com.example.models.StudentStatus
import com.example.reporting.AdminReportingAndReach
import com.example.ui.theme.*
import com.example.viewmodel.AppViewModel

@Composable
fun DriverDashboard(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf(0) } // 0: Route, 1: Boarding, 2: History

    BackHandler(enabled = activeTab != 0) {
        activeTab = 0
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = BackgroundColor,
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceColor,
                tonalElevation = 8.dp,
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                NavigationBarItem(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    icon = { Icon(Icons.Filled.Map, contentDescription = "Route") },
                    label = { Text("Route") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = GreenAccent,
                        unselectedIconColor = TextTertiaryColor,
                        indicatorColor = Surface3Color,
                        selectedTextColor = GreenAccent
                    ),
                    modifier = Modifier.testTag("driver_tab_route")
                )
                NavigationBarItem(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    icon = { Icon(Icons.Filled.HowToReg, contentDescription = "Boarding") },
                    label = { Text("Boarding") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = GreenAccent,
                        unselectedIconColor = TextTertiaryColor,
                        indicatorColor = Surface3Color,
                        selectedTextColor = GreenAccent
                    ),
                    modifier = Modifier.testTag("driver_tab_boarding")
                )
                NavigationBarItem(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    icon = { Icon(Icons.Filled.History, contentDescription = "History") },
                    label = { Text("History") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = GreenAccent,
                        unselectedIconColor = TextTertiaryColor,
                        indicatorColor = Surface3Color,
                        selectedTextColor = GreenAccent
                    ),
                    modifier = Modifier.testTag("driver_tab_history")
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (activeTab) {
                0 -> DriverRouteTab(viewModel)
                1 -> DriverBoardingTab(viewModel)
                2 -> DriverHistoryTab(viewModel)
            }
        }
    }
}

// ==========================================
// 1. DRIVER ROUTE TAB (DriverRouteTab)
// ==========================================
@Composable
fun DriverRouteTab(viewModel: AppViewModel) {
    val context = LocalContext.current
    val progress by viewModel.progress.collectAsState()
    val etaMinutes by viewModel.etaMinutes.collectAsState()
    val stops by viewModel.routeStops.collectAsState()
    val fleet by viewModel.adminFleetBuses.collectAsState()
    val boardedCount by viewModel.boardedCount.collectAsState()
    val kilimaniComplete by viewModel.kilimaniComplete.collectAsState()
    val driverNextStopName by viewModel.driverNextStopName.collectAsState()
    val currentUserName by viewModel.currentUserName.collectAsState()
    val mapsApiKey by viewModel.mapsApiKey.collectAsState()

    val driverBusPlate by viewModel.driverAssignedBusPlate.collectAsState()
    val students by viewModel.students.collectAsState()
    val distanceKm by viewModel.distanceKm.collectAsState()

    val isLiveGpsActive by viewModel.isLiveGpsTrackingActive.collectAsState()
    val driverGpsLat by viewModel.driverGpsLat.collectAsState()
    val driverGpsLng by viewModel.driverGpsLng.collectAsState()
    val driverSpeedKmh by viewModel.driverSpeedKmh.collectAsState()
    val telemetrySourceLabel by viewModel.telemetrySourceLabel.collectAsState()
    val locationErrorNotice by viewModel.locationErrorNotice.collectAsState()
    val rateLimitNotice by viewModel.rateLimitNotice.collectAsState()

    val effectiveBusPlate = driverBusPlate.ifBlank {
        students.firstOrNull { it.assignedBusPlate.isNotBlank() }?.assignedBusPlate.orEmpty()
    }
    val hasDriverOperationalData =
        effectiveBusPlate.isNotBlank() || stops.isNotEmpty() || com.example.BuildConfig.DEBUG

    var locationPermissionDenied by remember { mutableStateOf(false) }
    var showLocationDisclosureDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            locationPermissionDenied = false
            viewModel.startDriverGpsTracking()
        } else {
            locationPermissionDenied = true
        }
    }

    ScrollView(
        modifier = Modifier.fillMaxSize(),
        contentContainerStyle = Modifier.padding(16.dp)
    ) {
        // Map Hero Container
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
        ) {
            if (!com.example.BuildConfig.DEBUG && effectiveBusPlate.isNotBlank()) {
                com.example.components.TripLocation(fleet.filter { it.plate == effectiveBusPlate },
                    Modifier.fillMaxWidth().padding(top = 66.dp))
            } else if (hasDriverOperationalData) {
                MapHero(
                    progressPct = progress,
                    busPlate = effectiveBusPlate.ifBlank {
                        if (com.example.BuildConfig.DEBUG) "KDE 732X" else "Assigned Bus"
                    },
                    statusText = if (isLiveGpsActive) "Live GPS" else "Route Active",
                    etaMinutes = etaMinutes,
                    stops = stops,
                    customApiKey = mapsApiKey,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(SurfaceColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isLiveGpsActive) {
                            "Live GPS is active. Assign a bus and students to show the route map."
                        } else {
                            "Live map tracking will be available when a bus is assigned."
                        },
                        color = TextSecondaryColor,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            }

            // Customized Driver Badges (Top-Left and Top-Right overlaid)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Top-Left Driver Badge
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Surface2Color.copy(alpha = 0.95f))
                        .border(1.dp, BorderColor, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    val badgePlate = effectiveBusPlate.ifBlank {
                        if (com.example.BuildConfig.DEBUG) "KDE 732X" else ""
                    }
                    Text(
                        text = if (badgePlate.isNotBlank()) "$badgePlate • $currentUserName" else currentUserName,
                        color = TextPrimaryColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Top-Right Controls (SOS and Sign-out)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.triggerSOS() },
                        colors = ButtonDefaults.buttonColors(containerColor = RedAccent),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("sos_button")
                    ) {
                        Text("SOS", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    }

                    IconButton(
                        onClick = { viewModel.signOut() },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Surface2Color.copy(alpha = 0.95f))
                            .size(30.dp)
                    ) {
                        Icon(Icons.Filled.ExitToApp, contentDescription = "Exit", tint = RedAccent, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        DriverEmergency(viewModel)

        // Live GPS Telemetry Control Card
        SafiriCard(testTag = "driver_gps_telemetry_card") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isLiveGpsActive) Icons.Filled.GpsFixed else Icons.Filled.GpsNotFixed,
                            contentDescription = "GPS telemetry status",
                            tint = if (isLiveGpsActive) GreenAccent else AmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        SafiriTag(
                            text = telemetrySourceLabel,
                            color = if (isLiveGpsActive) GreenAccent else AmberAccent
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when {
                            isLiveGpsActive && telemetrySourceLabel == "WAITING FOR GPS" ->
                                "Waiting for a fresh location from your phone."
                            isLiveGpsActive ->
                                "Lat ${"%.5f".format(driverGpsLat)}, Lng ${"%.5f".format(driverGpsLng)} • $driverSpeedKmh km/h"
                            hasDriverOperationalData ->
                                "Enable GPS to share your bus location"
                            else ->
                                "Live GPS reporting will sync once a bus is assigned"
                        },
                        color = TextSecondaryColor,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Button(
                    onClick = {
                        if (isLiveGpsActive) {
                            viewModel.stopDriverGpsTracking()
                        } else if (DriverLocationTracker.hasLocationPermission(context)) {
                            locationPermissionDenied = false
                            viewModel.startDriverGpsTracking()
                        } else {
                            showLocationDisclosureDialog = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLiveGpsActive) Surface3Color else GreenAccent,
                        contentColor = if (isLiveGpsActive) TextPrimaryColor else BackgroundColor
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("driver_live_gps_btn")
                ) {
                    Text(
                        text = if (isLiveGpsActive) "Stop GPS" else "Enable GPS",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (locationPermissionDenied || locationErrorNotice != null || rateLimitNotice != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = locationErrorNotice ?: rateLimitNotice
                        ?: "Location permission was denied. Grant Fine or Coarse Location to stream live shuttle coordinates.",
                    color = AmberAccent,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (hasDriverOperationalData) {
            val totalStudentsCount = students.size.coerceAtLeast(1)
            val aboardDisplay = if (com.example.BuildConfig.DEBUG && students.size == 6) {
                "${12 + boardedCount} / 22"
            } else {
                "$boardedCount / $totalStudentsCount"
            }
            val nextStopDisplay = driverNextStopName.ifBlank {
                stops.firstOrNull { !it.isCompleted }?.name ?: "Complete"
            }
            val completedStopsCount = stops.count { it.isCompleted }
            val totalStopsCount = stops.size.coerceAtLeast(1)

            SafiriCard(testTag = "driver_metrics_card") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricTile(label = "ABOARD", value = aboardDisplay, modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(6.dp))
                    MetricTile(label = "NEXT STOP", value = nextStopDisplay, modifier = Modifier.weight(1.2f))
                    Spacer(modifier = Modifier.width(6.dp))
                    MetricTile(label = "ETA", value = if (etaMinutes > 0) "${etaMinutes}m" else "Unavailable", modifier = Modifier.weight(0.8f))
                    Spacer(modifier = Modifier.width(6.dp))
                    MetricTile(label = "DONE %", value = "${(progress * 100).toInt()}%", modifier = Modifier.weight(0.9f))
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SafiriCard(testTag = "driver_stops_checklist_card") {
                Text(
                    text = "ROUTE STOPS CHECKLIST",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (stops.isNotEmpty()) {
                    val firstPendingIndex = stops.indexOfFirst { !it.isCompleted }
                    stops.forEachIndexed { idx, stop ->
                        val isNext = !stop.isCompleted && (stop.isCurrent || idx == firstPendingIndex)
                        RouteChecklistRow(
                            name = stop.name,
                            done = stop.isCompleted,
                            active = isNext,
                            label = when {
                                stop.isCompleted -> "Completed"
                                isNext -> "Next stop"
                                else -> "Pending"
                            }
                        )
                    }
                } else {
                    Text(
                        text = "No stops scheduled yet for this bus.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SafiriCard(testTag = "trip_summary_card") {
                Text(
                    text = "TRIP PERFORMANCE SUMMARY",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))

                SummaryLabelRow(
                    label = "Assigned Bus Plate",
                    value = effectiveBusPlate.ifBlank { "Pending Assignment" }
                )
                SummaryLabelRow(label = "Distance Remaining", value = if (distanceKm > 0) "${distanceKm} km" else "Unavailable")
                SummaryLabelRow(label = "Stops Completed", value = "$completedStopsCount / $totalStopsCount")
                SummaryLabelRow(
                    label = "Students Confirmed Aboard",
                    value = "$boardedCount / $totalStudentsCount boarded"
                )
            }
        } else {
            SafiriCard(testTag = "driver_route_unavailable_card") {
                Text(
                    text = "Route, passenger, and trip metrics will appear after a bus and students are assigned.",
                    color = TextSecondaryColor,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    if (showLocationDisclosureDialog) {
        AlertDialog(
            onDismissRequest = { showLocationDisclosureDialog = false },
            containerColor = SurfaceColor,
            modifier = Modifier.testTag("driver_location_disclosure_dialog"),
            title = {
                Text(
                    text = "LIVE SHUTTLE LOCATION DISCLOSURE",
                    color = TextPrimaryColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Safiri collects precise device location while Live GPS is enabled so assigned parents and school dispatchers can follow your bus location.",
                        color = TextSecondaryColor,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Text(
                        text = "Location sharing runs only when you tap Enable GPS, displays an active notification with a Stop Sharing button, and stops immediately when you disable GPS or sign out.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLocationDisclosureDialog = false
                        val requested = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                Manifest.permission.POST_NOTIFICATIONS
                            )
                        } else {
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        }
                        permissionLauncher.launch(requested)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenAccent),
                    modifier = Modifier.testTag("driver_location_disclosure_continue_btn")
                ) {
                    Text("Continue", color = BackgroundColor, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLocationDisclosureDialog = false }) {
                    Text("Not Now", color = TextSecondaryColor)
                }
            }
        )
    }
}

// ==========================================
// 2. DRIVER BOARDING CHECKLIST TAB
// ==========================================
@Composable
fun DriverBoardingTab(viewModel: AppViewModel) {
    val context = LocalContext.current
    val students by viewModel.students.collectAsState()
    val boardedCount by viewModel.boardedCount.collectAsState()
    val kilimaniComplete by viewModel.kilimaniComplete.collectAsState()
    val driverNextStopName by viewModel.driverNextStopName.collectAsState()
    val driverBusPlate by viewModel.driverAssignedBusPlate.collectAsState()
    val stops by viewModel.routeStops.collectAsState()

    val effectiveBusPlate = driverBusPlate.ifBlank {
        students.firstOrNull { it.assignedBusPlate.isNotBlank() }?.assignedBusPlate.orEmpty()
    }
    val hasBoardingData =
        students.isNotEmpty() || effectiveBusPlate.isNotBlank() || com.example.BuildConfig.DEBUG

    ScrollView(
        modifier = Modifier.fillMaxSize(),
        contentContainerStyle = Modifier.padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "STUDENT BOARDING",
                color = TextPrimaryColor,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = { viewModel.signOut() }) {
                Icon(Icons.Filled.Logout, contentDescription = "Log out", tint = RedAccent)
            }
        }

        Text(
            text = if (hasBoardingData) {
                "Verify assigned students as they board ${effectiveBusPlate.ifBlank { "the shuttle" }}"
            } else {
                "Assigned students will appear here when a route is configured."
            },
            color = TextSecondaryColor,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        if (hasBoardingData) {
            val totalStudentsChecklist = students.size.coerceAtLeast(1)
            SafiriCard(testTag = "boarding_progress_card") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Checklist Progress", color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("$boardedCount / $totalStudentsChecklist boarded", color = GreenAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (boardedCount.toFloat() / totalStudentsChecklist.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = GreenAccent,
                    trackColor = Surface3Color
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Student checklist card
            SafiriCard(testTag = "students_checklist_card") {
                Text(
                    text = if (effectiveBusPlate.isNotBlank()) "BUS $effectiveBusPlate BOARDING ROSTER" else "BOARDING CHECKLIST",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))

                students.forEach { student ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Surface3Color)
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                StudentAvatarImage(
                                    photoUrl = student.photoUrl,
                                    initials = student.initials,
                                    accentColor = student.avatarColor,
                                    contentDescription = "${student.name} Photo",
                                    modifier = Modifier.size(40.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = student.name,
                                        color = TextPrimaryColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                     Row(
                                         verticalAlignment = Alignment.CenterVertically,
                                         modifier = Modifier.clickable {
                                             val cleanPhone = student.parentPhone.replace(" ", "").replace("-", "")
                                             if (cleanPhone.isNotBlank()) {
                                                 try {
                                                     val intent = Intent(Intent.ACTION_DIAL).apply {
                                                         data = Uri.parse("tel:$cleanPhone")
                                                     }
                                                     context.startActivity(intent)
                                                 } catch (_: Exception) {}
                                             }
                                         }
                                     ) {
                                         Text(
                                             text = "Parent: ${student.parentName} (${student.parentPhone}) • ${student.pickupStop}",
                                             color = TextSecondaryColor,
                                             fontSize = 11.sp
                                         )
                                         Spacer(modifier = Modifier.width(4.dp))
                                         Icon(
                                             imageVector = Icons.Filled.Call,
                                             contentDescription = "Call Parent",
                                             tint = GreenAccent,
                                             modifier = Modifier.size(12.dp)
                                         )
                                     }
                                }
                            }

                            val tagColor = when (student.status) {
                                StudentStatus.BOARDED -> GreenAccent
                                StudentStatus.DROPPED_OFF -> AccentBlue
                                StudentStatus.ABSENT -> RedAccent
                                StudentStatus.NOT_BOARDED -> AmberAccent
                            }
                            val tagText = when (student.status) {
                                StudentStatus.BOARDED -> "Boarded ✓"
                                StudentStatus.DROPPED_OFF -> "Dropped Off"
                                StudentStatus.ABSENT -> "ABSENT"
                                StudentStatus.NOT_BOARDED -> "Waiting"
                            }
                            SafiriTag(text = tagText, color = tagColor)
                        }

                        if (!student.parentNote.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AmberAccent.copy(alpha = 0.15f))
                                    .border(1.dp, AmberAccent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "Note from Parent: \"${student.parentNote}\"",
                                    color = AmberAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (!student.absentReason.isNullOrBlank() && student.status == StudentStatus.ABSENT) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(RedAccent.copy(alpha = 0.15f))
                                    .border(1.dp, RedAccent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "Parent marked ABSENT: ${student.absentReason}",
                                    color = RedAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val msg = AdminReportingAndReach.buildQuickReachMessage(
                                        student = student,
                                        schoolName = student.schoolName
                                    )
                                    AdminReportingAndReach.launchWhatsAppReach(context, student.parentPhone, msg)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("driver_whatsapp_btn_${student.id}"),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Filled.Chat, contentDescription = "WhatsApp Parent", tint = GreenAccent, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("WhatsApp", fontSize = 11.sp, color = GreenAccent, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    val msg = AdminReportingAndReach.buildQuickReachMessage(
                                        student = student,
                                        schoolName = student.schoolName
                                    )
                                    AdminReportingAndReach.launchSmsReach(context, student.parentPhone, msg)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("driver_sms_btn_${student.id}"),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Filled.Sms, contentDescription = "SMS Parent", tint = AccentBlue, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("SMS", fontSize = 11.sp, color = AccentBlue, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (student.status != StudentStatus.BOARDED) {
                                Button(
                                    onClick = { viewModel.updateStudentStatus(student.id, StudentStatus.BOARDED) },
                                    colors = ButtonDefaults.buttonColors(containerColor = GreenAccent),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Board Student", color = BackgroundColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }

                            if (student.status == StudentStatus.BOARDED) {
                                Button(
                                    onClick = { viewModel.updateStudentStatus(student.id, StudentStatus.DROPPED_OFF) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Arrived / Drop Off", color = BackgroundColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }

                            if (student.status != StudentStatus.NOT_BOARDED) {
                                OutlinedButton(
                                    onClick = { viewModel.updateStudentStatus(student.id, StudentStatus.NOT_BOARDED) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Reset", fontSize = 11.sp, color = TextSecondaryColor)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                val activeStopLabel = stops.firstOrNull { !it.isCompleted }?.name
                    ?: driverNextStopName.ifBlank { "Current Stop" }
                Button(
                    onClick = { viewModel.setKilimaniComplete() },
                    enabled = !kilimaniComplete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (kilimaniComplete) Surface3Color else GreenAccent,
                        disabledContainerColor = Surface3Color
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("mark_complete_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (kilimaniComplete) "Stop pickup complete ✓" else "Mark $activeStopLabel complete",
                        color = if (kilimaniComplete) TextSecondaryColor else BackgroundColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            com.example.components.TripResetCard(
                title = "Reset Bus for Next Trip",
                subtitle = if (effectiveBusPlate.isNotBlank()) {
                    "Clear boarding statuses on Bus $effectiveBusPlate"
                } else {
                    "Assign a bus to reset its roster"
                },
                allowIncludeAbsent = false,
                resetCountProvider = { _ ->
                    com.example.models.TripResetPolicy.eligibleStudents(
                        students = students,
                        role = com.example.models.UserRole.DRIVER,
                        driverBusPlate = effectiveBusPlate,
                        includeAbsent = false
                    ).size
                },
                onConfirmReset = { session, _, onDone ->
                    viewModel.resetRosterForTrip(session, includeAbsent = false, onComplete = onDone)
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Reveal Next Stop card when complete
            AnimatedVisibility(visible = kilimaniComplete) {
                val nextStopDisplay = stops.firstOrNull { !it.isCompleted }?.name
                    ?: driverNextStopName.ifBlank { "School Destination" }
                SafiriCard(testTag = "next_stop_card") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.DirectionsTransit, contentDescription = "Transit", tint = AccentBlue)
                        Text(
                            text = "UPCOMING STATION INSTRUCTIONS",
                            color = TextTertiaryColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = nextStopDisplay,
                        color = TextPrimaryColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Proceed along your assigned corridor and confirm seatbelts and attendance before opening doors at $nextStopDisplay.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

        } else {
            SafiriCard(testTag = "driver_students_unavailable_card") {
                Text(
                    text = "Student boarding is unavailable until students and a route are assigned to this driver.",
                    color = TextSecondaryColor,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(40.dp))
    }
}

// ==========================================
// 3. TRIP HISTORY & ANALYTICS TAB
// ==========================================
@Composable
fun DriverHistoryTab(viewModel: AppViewModel) {
    val context = LocalContext.current
    val students by viewModel.students.collectAsState()
    val stops by viewModel.routeStops.collectAsState()
    val journeyEvents by viewModel.journeyEvents.collectAsState()
    val boardedCount by viewModel.boardedCount.collectAsState()
    val driverBusPlate by viewModel.driverAssignedBusPlate.collectAsState()
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }

    ScrollView(
        modifier = Modifier.fillMaxSize(),
        contentContainerStyle = Modifier.padding(16.dp)
    ) {
        Text(
            text = "TRIP PERFORMANCE STATS",
            color = TextPrimaryColor,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Analyze trip logs & boarding performance",
            color = TextSecondaryColor,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        if (com.example.BuildConfig.DEBUG) {
            // Metrics Summary Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(label = "THIS WEEK RATE", value = "87%", modifier = Modifier.weight(1f))
                MetricTile(label = "LAST WEEK RATE", value = "82%", modifier = Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Weekdays on-time bar chart (Mon-Fri)
            SafiriCard(testTag = "on_time_chart_card") {
                Text(
                    text = "ON-TIME RATE BY WEEKDAY",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(24.dp))

                // Mon: 75, Tue: 88, Wed: 92 (Highlighted), Thu: 80, Fri: 87
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    ChartBar(day = "Mon", rate = 75, highlighted = false)
                    ChartBar(day = "Tue", rate = 88, highlighted = false)
                    ChartBar(day = "Wed", rate = 92, highlighted = true) // Wednesday highlighted
                    ChartBar(day = "Thu", rate = 80, highlighted = false)
                    ChartBar(day = "Fri", rate = 87, highlighted = false)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Recent Trips list
            SafiriCard(testTag = "recent_trips_history_card") {
                Text(
                    text = "RECENT SHUTTLES LOGS",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))

                TripHistoryRow(date = "Today Morning", duration = "06:45 AM - 07:22 AM", delay = "On time", color = GreenAccent)
                TripHistoryRow(date = "Yesterday Evening", duration = "03:48 PM - 04:30 PM", delay = "+8 min", color = AmberAccent)
                TripHistoryRow(date = "Yesterday Morning", duration = "06:42 AM - 07:18 AM", delay = "On time", color = GreenAccent)
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Monthly stats card
            SafiriCard(testTag = "monthly_stats_card") {
                Text(
                    text = "MONTHLY TOTAL RECORD",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))

                SummaryLabelRow("Total Trips Dispatched", "22")
                SummaryLabelRow("On-Time Trips Rate", "19 / 22 (86%)")
                SummaryLabelRow("Students Transported", "484 kids")
                SummaryLabelRow("Odometer Distance covered", "312 km")
            }
        } else if (students.isNotEmpty() || journeyEvents.isNotEmpty()) {
            val droppedOffCount = students.count { it.status == StudentStatus.DROPPED_OFF }
            val absentCount = students.count { it.status == StudentStatus.ABSENT }
            val completedStops = stops.count { it.isCompleted }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(label = "BOARDED", value = "$boardedCount", modifier = Modifier.weight(1f))
                MetricTile(label = "ARRIVED", value = "$droppedOffCount", modifier = Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(16.dp))

            SafiriCard(testTag = "monthly_stats_card") {
                Text(
                    text = "ACTIVE SHIFT SUMMARY",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(modifier = Modifier.height(12.dp))

                SummaryLabelRow("Assigned Bus", driverBusPlate.ifBlank { "Pending" })
                SummaryLabelRow("Assigned Students", "${students.size}")
                SummaryLabelRow("Marked Absent", "$absentCount")
                SummaryLabelRow("Stops Completed", "$completedStops / ${stops.size.coerceAtLeast(1)}")
            }

            if (journeyEvents.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                SafiriCard(testTag = "recent_trips_history_card") {
                    Text(
                        text = "RECENT BOARDING EVENTS",
                        color = TextTertiaryColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    journeyEvents.take(10).forEach { ev ->
                        val studentLabel = students.find { it.id == ev.studentId }?.name ?: ev.stopName
                        TripHistoryRow(
                            date = studentLabel,
                            duration = "${ev.stopName} • ${ev.timestamp}",
                            delay = ev.eventType.name,
                            color = GreenAccent
                        )
                    }
                }
            }
        } else {
            SafiriCard(testTag = "driver_history_unavailable_card") {
                Text(
                    text = "Trip history and performance metrics will appear after completed trips or boarding events are recorded.",
                    color = TextSecondaryColor,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        SafiriCard(testTag = "driver_privacy_account_card") {
            Text(
                text = "PRIVACY & ACCOUNT",
                color = TextTertiaryColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showPrivacyDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("driver_privacy_info_button"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.PrivacyTip, contentDescription = "Privacy & Data Safety", tint = AccentBlue)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Privacy & Data Safety", color = TextPrimaryColor, fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = { showDeleteAccountDialog = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RedAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("driver_delete_account_button"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.DeleteForever, contentDescription = "Delete Account", tint = RedAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete Account", color = RedAccent, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            containerColor = SurfaceColor,
            title = {
                Text(
                    text = "PRIVACY & DATA SAFETY",
                    color = TextPrimaryColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "• Account & Identity: Your name, email, and driver assignment are used to authenticate your portal session.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Text(
                        text = "• Live Shuttle Location: GPS coordinates are shared only while Live GPS tracking is active and are visible solely to your school dispatch and assigned parents.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Text(
                        text = "• Data Control: You can stop GPS sharing at any time from the notification bar or delete your account below.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showPrivacyDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)
                ) {
                    Text("Close", color = BackgroundColor, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDeletingAccount) showDeleteAccountDialog = false },
            containerColor = SurfaceColor,
            modifier = Modifier.testTag("driver_delete_account_confirm_dialog"),
            title = {
                Text(
                    text = "DELETE ACCOUNT?",
                    color = RedAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "This permanently deletes your Safiri login profile, notification tokens, and local preferences from this device. School fleet records remain managed by your school administrator.",
                    color = TextSecondaryColor,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    enabled = !isDeletingAccount,
                    onClick = {
                        isDeletingAccount = true
                        viewModel.deleteCurrentAccount { success, msg ->
                            isDeletingAccount = false
                            if (success) showDeleteAccountDialog = false
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RedAccent)
                ) {
                    Text(if (isDeletingAccount) "Deleting..." else "Delete Permanently", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDeletingAccount,
                    onClick = { showDeleteAccountDialog = false }
                ) {
                    Text("Cancel", color = TextSecondaryColor)
                }
            }
        )
    }
}

@Composable
fun RouteChecklistRow(name: String, done: Boolean, active: Boolean, label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (done) GreenAccent.copy(alpha = 0.15f)
                        else if (active) AccentBlue.copy(alpha = 0.15f)
                        else Surface3Color
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (done) Icons.Filled.Check else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = "Status",
                    tint = if (done) GreenAccent else if (active) AccentBlue else TextTertiaryColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = name,
                color = if (done) TextSecondaryColor else TextPrimaryColor,
                fontSize = 14.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
            )
        }

        SafiriTag(
            text = label,
            color = if (done) GreenAccent else if (active) AccentBlue else TextTertiaryColor
        )
    }
}

@Composable
fun ChartBar(day: String, rate: Int, highlighted: Boolean) {
    val barColor = if (highlighted) AccentBlue else Surface3Color
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
        modifier = Modifier.fillMaxHeight()
    ) {
        Text(
            text = "$rate%",
            color = if (highlighted) AccentBlue else TextSecondaryColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .width(36.dp)
                .fillMaxHeight(rate.toFloat() / 110f) // Scale safely
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .background(barColor)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = day,
            color = if (highlighted) TextPrimaryColor else TextTertiaryColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun SummaryLabelRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = TextSecondaryColor, fontSize = 13.sp)
        Text(text = value, color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun DriverEmergency(viewModel: AppViewModel, showButton: Boolean = false) {
    val alerts by viewModel.activeAlerts.collectAsState()
    val notice by viewModel.sosNotice.collectAsState()
    val context = LocalContext.current
    val active = alerts.firstOrNull { it.isSos }
    val status = when {
        active?.acknowledged == true -> "School dispatch acknowledged this SOS."
        active != null -> "SOS saved. Waiting for school acknowledgement."
        else -> notice
    }
    if (showButton || status != null) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            if (status != null) Text(status, color = RedAccent, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showButton && active == null) {
                    Button(onClick = { viewModel.triggerSOS() },
                        colors = ButtonDefaults.buttonColors(containerColor = RedAccent)) { Text("SOS") }
                }
                TextButton(onClick = {
                    val dial = android.content.Intent(android.content.Intent.ACTION_DIAL)
                    try {
                        context.startActivity(dial)
                    } catch (_: android.content.ActivityNotFoundException) {
                        android.widget.Toast.makeText(context, "Call dispatch from another phone.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }) { Text("Open phone dialler") }
            }
        }
    }
}
