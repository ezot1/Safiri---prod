package com.example.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.components.*
import com.example.models.AlertSeverity
import com.example.models.InterportalMessage
import com.example.models.JourneyEvent
import com.example.models.JourneyEventType
import com.example.models.NotificationDeliveryChannel
import com.example.models.Student
import com.example.models.StudentStatus
import com.example.models.allowsParentAttendance
import com.example.notifications.SafiriNotificationManager
import com.example.ui.theme.*
import com.example.viewmodel.AppViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ParentDashboard(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf(0) } // 0: Track, 1: Alerts, 2: Me
    val themeMode by viewModel.themeMode.collectAsState()
    val activeAlerts by viewModel.activeAlerts.collectAsState()

    BackHandler(enabled = activeTab != 0) {
        activeTab = 0
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = BackgroundColor,
        topBar = {
            // Moovit-style Brand Top Header
            Surface(
                color = SurfaceColor,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MoovitOrange),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DirectionsBus,
                                contentDescription = "Safiri Transit",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "SAFIRI",
                                    color = TextPrimaryColor,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.5.sp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(AccentBlue.copy(alpha = 0.15f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "SCHOOL TRANSIT",
                                        color = AccentBlue,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(GreenAccent)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "School Shuttle • Live GPS",
                                    color = TextSecondaryColor,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    // Theme Toggle Button (Light / Dark Mode)
                    IconButton(
                        onClick = { viewModel.toggleThemeMode() },
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Surface3Color)
                            .testTag("theme_mode_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (themeMode == AppThemeMode.LIGHT) Icons.Filled.DarkMode else Icons.Filled.LightMode,
                            contentDescription = "Toggle Dark/Light Mode",
                            tint = if (themeMode == AppThemeMode.LIGHT) TextPrimaryColor else AmberAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceColor,
                tonalElevation = 8.dp,
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                NavigationBarItem(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    icon = { Icon(Icons.Filled.DirectionsBus, contentDescription = "Live Track") },
                    label = { Text("Track", fontSize = 11.sp, fontWeight = if (activeTab == 0) FontWeight.Bold else FontWeight.Normal) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AccentBlue,
                        unselectedIconColor = TextTertiaryColor,
                        selectedTextColor = AccentBlue,
                        unselectedTextColor = TextTertiaryColor,
                        indicatorColor = AccentBlue.copy(alpha = 0.15f)
                    ),
                    modifier = Modifier.testTag("parent_tab_home")
                )
                NavigationBarItem(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (activeAlerts.isNotEmpty()) {
                                    Badge(
                                        containerColor = RedAccent,
                                        contentColor = Color.White
                                    ) {
                                        Text("${activeAlerts.size}")
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Filled.Notifications, contentDescription = "Alerts")
                        }
                    },
                    label = { Text("Alerts", fontSize = 11.sp, fontWeight = if (activeTab == 1) FontWeight.Bold else FontWeight.Normal) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AccentBlue,
                        unselectedIconColor = TextTertiaryColor,
                        selectedTextColor = AccentBlue,
                        unselectedTextColor = TextTertiaryColor,
                        indicatorColor = AccentBlue.copy(alpha = 0.15f)
                    ),
                    modifier = Modifier.testTag("parent_tab_alerts")
                )
                NavigationBarItem(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    icon = { Icon(Icons.Filled.Person, contentDescription = "Me") },
                    label = { Text("Me", fontSize = 11.sp, fontWeight = if (activeTab == 2) FontWeight.Bold else FontWeight.Normal) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AccentBlue,
                        unselectedIconColor = TextTertiaryColor,
                        selectedTextColor = AccentBlue,
                        unselectedTextColor = TextTertiaryColor,
                        indicatorColor = AccentBlue.copy(alpha = 0.15f)
                    ),
                    modifier = Modifier.testTag("parent_tab_profile")
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (activeTab) {
                0 -> ParentHomeTab(viewModel)
                1 -> ParentAlertsTab(viewModel)
                2 -> ParentMeTab(viewModel)
            }
        }
    }
}

// ==========================================
// 1. HOME TAB (ParentHomeTab)
// ==========================================
@Composable
fun ParentHomeTab(viewModel: AppViewModel) {
    val progress by viewModel.progress.collectAsState()
    val etaMinutes by viewModel.etaMinutes.collectAsState()
    val distanceKm by viewModel.distanceKm.collectAsState()
    val stopsLeft by viewModel.stopsLeft.collectAsState()
    val progressPct by viewModel.progressPct.collectAsState()
    val stops by viewModel.routeStops.collectAsState()

    val currentChild by viewModel.currentChild.collectAsState()
    val journeyEvents by viewModel.journeyEvents.collectAsState()
    val currentUserName by viewModel.currentUserName.collectAsState()

    val fleet by viewModel.adminFleetBuses.collectAsState()
    val nearbyStations by viewModel.nearbyStations.collectAsState()
    val hasLiveRouteData = currentChild != null && stops.isNotEmpty()
    val assignedBusPlate = currentChild?.assignedBusPlate.orEmpty()
    val trackedStopPoints = remember(nearbyStations, assignedBusPlate) {
        nearbyStations.mapIndexed { idx, st ->
            com.example.models.RouteStopPoint(
                name = st.name,
                lat = st.latitude,
                lng = st.longitude,
                busPlate = assignedBusPlate,
                order = idx + 1
            )
        }
    }
    val parentTargetStop = remember(trackedStopPoints, currentChild?.pickupStop) {
        val pickup = currentChild?.pickupStop.orEmpty()
        trackedStopPoints.firstOrNull { pickup.isNotBlank() && it.name.equals(pickup, ignoreCase = true) }
    }

    val mapsApiKey by viewModel.mapsApiKey.collectAsState()

    // Smooth scrolling layout for Parent Home Tab
    val parentScrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(parentScrollState)
    ) {
        if (!com.example.BuildConfig.DEBUG && assignedBusPlate.isNotBlank()) {
            com.example.components.TripLocation(
                buses = fleet.filter { it.plate == assignedBusPlate },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                stops = trackedStopPoints,
                targetStop = parentTargetStop
            )
        } else if (hasLiveRouteData && com.example.BuildConfig.DEBUG) {
            MapHero(
                progressPct = progress,
                busPlate = assignedBusPlate,
                statusText = "On Route",
                etaMinutes = etaMinutes,
                stops = stops,
                customApiKey = mapsApiKey,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
            )
        } else {
            SafiriCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    text = if (currentChild == null) {
                        "No student is linked to this account yet."
                    } else {
                        "Live route information is not available yet."
                    },
                    color = TextSecondaryColor,
                    fontSize = 13.sp
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 120.dp, start = 16.dp, end = 16.dp, top = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Surface3Color)
                    .align(Alignment.CenterHorizontally)
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (currentChild != null) {
                ChildSpecificGreetingCard(
                    child = currentChild,
                    parentName = currentUserName,
                    etaMinutes = etaMinutes,
                    viewModel = viewModel
                )

                Spacer(modifier = Modifier.height(14.dp))

                if (hasLiveRouteData) {
                    ChildJourneyTimelineCard(
                        child = currentChild,
                        events = journeyEvents,
                        etaMinutes = etaMinutes
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                ChildActivityFeedCard(
                    child = currentChild,
                    events = journeyEvents
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            if (hasLiveRouteData && com.example.BuildConfig.DEBUG) {
                SafiriCard(testTag = "eta_card") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "$etaMinutes",
                                color = AccentBlue,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = " min to school",
                                color = TextSecondaryColor,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        SafiriTag(text = "On Time", color = GreenAccent)
                    }
                    Text(
                        text = "Bus $assignedBusPlate is en route to ${currentChild?.schoolName?.ifBlank { "school" } ?: "school"}",
                        color = TextPrimaryColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricTile(
                            label = "DISTANCE REM.",
                            value = "${distanceKm} km",
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MetricTile(
                            label = "STOPS LEFT",
                            value = "$stopsLeft",
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MetricTile(
                            label = "PROGRESS",
                            value = "$progressPct%",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = AccentBlue,
                        trackColor = Surface3Color,
                    )
                }
            } else {
                SafiriCard(testTag = "eta_card") {
                    Text(
                        text = "Arrival estimates are unavailable. Check the last GPS update and boarding status.",
                        color = TextSecondaryColor,
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Interconnected Real-time Cards
            ParentSOSAlertCard(viewModel)
            ParentChildrenSyncCard(viewModel)
            Spacer(modifier = Modifier.height(14.dp))
            ParentDriverMessageCard(viewModel)
            Spacer(modifier = Modifier.height(14.dp))
            if (hasLiveRouteData) {
                LiveJourneyShareCard(viewModel)
                Spacer(modifier = Modifier.height(14.dp))
            }

            if (hasLiveRouteData) {
                val child = currentChild
                val pickup = child?.pickupStop?.ifBlank { "Assigned Stop" } ?: "Assigned Stop"
                val school = child?.schoolName?.ifBlank { "School Campus" } ?: "School Campus"
                val isBoarded = child?.status == StudentStatus.BOARDED
                val isArrived = child?.status == StudentStatus.DROPPED_OFF
                val isAbsent = child?.status == StudentStatus.ABSENT
                SafiriCard(testTag = "schedule_card") {
                    Text(
                        text = "TODAY'S SCHEDULE",
                        color = TextTertiaryColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    ScheduleRow(
                        time = child?.boardedTime ?: "Scheduled",
                        label = "Pickup stop • $pickup",
                        status = when {
                            isAbsent -> "Absent"
                            isBoarded || isArrived -> "Boarded"
                            else -> "Scheduled"
                        },
                        color = when {
                            isAbsent -> RedAccent
                            isBoarded || isArrived -> GreenAccent
                            else -> AccentBlue
                        },
                        active = !isBoarded && !isArrived && !isAbsent
                    )
                    ScheduleRow(
                        time = if (isArrived) "Completed" else if (etaMinutes > 0) "~${etaMinutes}m ETA" else "Pending",
                        label = "Transit to school • $school",
                        status = when {
                            isAbsent -> "Skipped"
                            isArrived -> "Arrived"
                            isBoarded -> "En Route"
                            else -> "Pending"
                        },
                        color = when {
                            isAbsent -> RedAccent
                            isArrived -> GreenAccent
                            isBoarded -> AccentBlue
                            else -> TextTertiaryColor
                        },
                        active = isBoarded
                    )
                    ScheduleRow(
                        time = "PM Return",
                        label = "Return drop-off • $pickup",
                        status = if (isAbsent) "Skipped" else "Scheduled",
                        color = if (isAbsent) RedAccent else TextTertiaryColor,
                        active = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

// ==========================================
// 2. ALERTS TAB (ParentAlertsTab)
// ==========================================
@Composable
fun ParentAlertsTab(viewModel: AppViewModel) {
    val alerts by viewModel.activeAlerts.collectAsState()

    ScrollView(
        modifier = Modifier.fillMaxSize(),
        contentContainerStyle = Modifier.padding(16.dp)
    ) {
        Text(
            text = "SERVICE ALERTS",
            color = TextPrimaryColor,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Active transit announcements & road warnings",
            color = TextSecondaryColor,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        // Alerts List Card
        SafiriCard(testTag = "alerts_list_card") {
            if (alerts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No active service alerts.", color = TextSecondaryColor, fontSize = 14.sp)
                }
            } else {
                alerts.forEach { alert ->
                    val color = when (alert.severity) {
                        AlertSeverity.DANGER -> RedAccent
                        AlertSeverity.WARNING -> AmberAccent
                        AlertSeverity.INFO -> AccentBlue
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(color)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(text = alert.title, color = TextPrimaryColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                SafiriTag(text = alert.status, color = color)
                            }
                            Text(text = alert.detail, color = TextSecondaryColor, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp))
                            Text(text = alert.timestamp, color = TextTertiaryColor, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    HorizontalDivider(color = BorderColor)
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // School Transport Safety & Support Desk
        SafiriCard(testTag = "school_transport_safety_card") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(GreenAccent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = "School Safety",
                            tint = GreenAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "SCHOOL TRANSIT SAFETY PROTOCOL",
                            color = GreenAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                        Text(
                            text = "All school shuttles monitored via GPS & NFC check-in",
                            color = TextSecondaryColor,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Surface3Color)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.SupportAgent,
                    contentDescription = "Transport Helpdesk",
                    tint = AccentBlue,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "School Transport Desk",
                        color = TextPrimaryColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Contact your school for dispatch support.",
                        color = TextSecondaryColor,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

// ==========================================
// 3. ME TAB (ParentMeTab)
// ==========================================
@Composable
fun ParentMeTab(viewModel: AppViewModel) {
    val context = LocalContext.current
    val t1 by viewModel.toggleTenMin.collectAsState()
    val t2 by viewModel.toggleChildBoarded.collectAsState()
    val t3 by viewModel.toggleDelayWarning.collectAsState()
    val t4 by viewModel.toggleTripCompleted.collectAsState()
    val currentUserName by viewModel.currentUserName.collectAsState()
    val currentUserEmail by viewModel.currentUser.collectAsState()
    val currentUserPhone by viewModel.currentUserPhone.collectAsState()
    val currentChild by viewModel.currentChild.collectAsState()

    var showEditProfileDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var parentName by remember(currentUserName) { mutableStateOf(currentUserName) }
    var parentPhone by remember(currentUserPhone) {
        mutableStateOf(
            currentUserPhone.ifBlank {
                if (com.example.BuildConfig.DEBUG) "+254 712 345 678" else ""
            }
        )
    }

    // Dynamically calculate initials
    val initials = remember(parentName) {
        parentName.split(" ")
            .filter { it.isNotEmpty() }
            .take(2)
            .map { it[0].uppercaseChar() }
            .joinToString("")
            .ifEmpty { "P" }
    }

    ScrollView(
        modifier = Modifier.fillMaxSize(),
        contentContainerStyle = Modifier.padding(16.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Avatar
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(
                    androidx.compose.ui.graphics.Brush.radialGradient(
                        colors = listOf(AccentBlue, PurpleAccent)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(text = initials, color = BackgroundColor, fontSize = 28.sp, fontWeight = FontWeight.Black)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { showEditProfileDialog = true }
                .padding(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = parentName, color = TextPrimaryColor, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "Edit Profile",
                    tint = AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable {
                    val clean = parentPhone.replace(" ", "").replace("-", "")
                    if (clean.isNotBlank()) {
                        try {
                            val intent = Intent(Intent.ACTION_DIAL).apply {
                                data = Uri.parse("tel:$clean")
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {}
                    } else {
                        showEditProfileDialog = true
                    }
                }
            ) {
                Text(
                    text = parentPhone.ifBlank { "Tap to add phone number" },
                    color = TextSecondaryColor,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.Filled.Phone, contentDescription = "Call", tint = GreenAccent, modifier = Modifier.size(12.dp))
            }
            if (currentUserEmail != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = currentUserEmail ?: "", color = TextTertiaryColor, fontSize = 11.sp)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        SafiriTag(text = "Parent Account", color = AccentBlue)

        val linkedChild = currentChild
        if (linkedChild != null) {
            Spacer(modifier = Modifier.height(20.dp))
            var isUploadingPhoto by remember { mutableStateOf(false) }
            val childPhotoLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.PickVisualMedia()
            ) { uri ->
                if (uri != null) {
                    isUploadingPhoto = true
                    viewModel.uploadStudentPhotoToSupabase(linkedChild.id, uri) { _, msg ->
                        isUploadingPhoto = false
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            SafiriCard(testTag = "parent_student_photo_card") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StudentAvatarImage(
                        photoUrl = linkedChild.photoUrl,
                        initials = linkedChild.initials,
                        accentColor = linkedChild.avatarColor,
                        contentDescription = "${linkedChild.name} Photo",
                        modifier = Modifier.size(56.dp),
                        borderWidth = 1.5.dp,
                        fontSize = 18.sp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "STUDENT PROFILE & PHOTO",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                        Text(
                            text = linkedChild.name,
                            color = TextPrimaryColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = buildString {
                                append(linkedChild.assignedBusPlate.ifBlank { "Pending bus assignment" })
                                append(" • ")
                                append(viewModel.cloudStorageProviderLabel)
                            },
                            color = TextSecondaryColor,
                            fontSize = 11.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        childPhotoLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !isUploadingPhoto,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("parent_upload_child_photo_button")
                ) {
                    if (isUploadingPhoto) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Uploading photo...", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(
                            imageVector = Icons.Filled.CloudUpload,
                            contentDescription = "Upload Student Photo",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Update Child Photo", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Notification toggles card
        var notificationsPermitted by remember {
            mutableStateOf(SafiriNotificationManager.hasNotificationPermission(context))
        }
        val notificationPermissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->
            notificationsPermitted = granted
            if (granted) {
                SafiriNotificationManager.ensureChannels(context)
            }
        }

        SafiriCard(testTag = "notification_toggles_card") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.NotificationsActive, contentDescription = "Alerts", tint = AccentBlue)
                Text(
                    text = "NOTIFICATION SETTINGS",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsPermitted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AmberAccent.copy(alpha = 0.14f))
                        .border(1.dp, AmberAccent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Device Alerts Disabled",
                            color = TextPrimaryColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Allow notifications for boarding & SOS alerts",
                            color = TextSecondaryColor,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("parent_enable_notifications_btn")
                    ) {
                        Text("Allow", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            ToggleRow(
                label = "Bus 10 min away",
                subLabel = "Ping when shuttle is approaching your block",
                checked = t1,
                onCheckedChange = { viewModel.updateParentNotificationToggles(tenMin = it) }
            )
            HorizontalDivider(color = BorderColor)
            ToggleRow(
                label = "Child boarded",
                subLabel = "Instant notification when student logs onto bus",
                checked = t2,
                onCheckedChange = { viewModel.updateParentNotificationToggles(childBoarded = it) }
            )
            HorizontalDivider(color = BorderColor)
            ToggleRow(
                label = "Delay warnings",
                subLabel = "Alert if severe gridlock affects ETA by 5+ mins",
                checked = t3,
                onCheckedChange = { viewModel.updateParentNotificationToggles(delayWarning = it) }
            )
            HorizontalDivider(color = BorderColor)
            ToggleRow(
                label = "Trip completed",
                subLabel = "Alert notification when bus reaches safe school destination",
                checked = t4,
                onCheckedChange = { viewModel.updateParentNotificationToggles(tripCompleted = it) }
            )
            HorizontalDivider(color = BorderColor)
            Spacer(modifier = Modifier.height(12.dp))
            val selectedChannel by viewModel.notificationDeliveryChannel.collectAsState()
            Text(
                text = "ALERT DELIVERY CHANNEL",
                color = TextTertiaryColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (viewModel.supportsCloudPush) "Choose how you receive boarding and delay alerts."
                    else "Keep Safiri open and online for alerts. Background push is unavailable on this phone.",
                color = TextSecondaryColor,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NotificationDeliveryChannel.entries.forEach { channel ->
                    val isSelected = selectedChannel == channel
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            viewModel.updateNotificationDeliveryChannel(channel) { _, message ->
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        },
                        label = {
                            Text(
                                text = if (!viewModel.supportsCloudPush && channel == NotificationDeliveryChannel.PUSH) "In app" else channel.label,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AccentBlue.copy(alpha = 0.2f),
                            selectedLabelColor = AccentBlue
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("parent_channel_${channel.name.lowercase()}")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Appearance & Theme Mode Card (Dark, Light, System)
        val currentThemeMode by viewModel.themeMode.collectAsState()
        SafiriCard(testTag = "appearance_theme_card") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.Palette, contentDescription = "Appearance", tint = MoovitOrange)
                Text(
                    text = "APPEARANCE & THEME",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Choose your preferred color theme for maps, lines & timetables",
                color = TextSecondaryColor,
                fontSize = 12.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Light Mode Option
                val isLightSelected = currentThemeMode == AppThemeMode.LIGHT
                Surface(
                    onClick = { viewModel.setThemeMode(AppThemeMode.LIGHT) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isLightSelected) AccentBlue.copy(alpha = 0.15f) else Surface3Color,
                    border = BorderStroke(1.5.dp, if (isLightSelected) AccentBlue else BorderColor),
                    modifier = Modifier
                        .weight(1f)
                        .height(72.dp)
                        .testTag("theme_option_light")
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LightMode,
                            contentDescription = "Light Theme",
                            tint = if (isLightSelected) AccentBlue else TextSecondaryColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Light",
                            color = if (isLightSelected) AccentBlue else TextPrimaryColor,
                            fontSize = 12.sp,
                            fontWeight = if (isLightSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }

                // Dark Mode Option
                val isDarkSelected = currentThemeMode == AppThemeMode.DARK
                Surface(
                    onClick = { viewModel.setThemeMode(AppThemeMode.DARK) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isDarkSelected) AccentBlue.copy(alpha = 0.15f) else Surface3Color,
                    border = BorderStroke(1.5.dp, if (isDarkSelected) AccentBlue else BorderColor),
                    modifier = Modifier
                        .weight(1f)
                        .height(72.dp)
                        .testTag("theme_option_dark")
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DarkMode,
                            contentDescription = "Dark Theme",
                            tint = if (isDarkSelected) AccentBlue else TextSecondaryColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Dark",
                            color = if (isDarkSelected) AccentBlue else TextPrimaryColor,
                            fontSize = 12.sp,
                            fontWeight = if (isDarkSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }

                // System Default Option
                val isSystemSelected = currentThemeMode == AppThemeMode.SYSTEM
                Surface(
                    onClick = { viewModel.setThemeMode(AppThemeMode.SYSTEM) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSystemSelected) AccentBlue.copy(alpha = 0.15f) else Surface3Color,
                    border = BorderStroke(1.5.dp, if (isSystemSelected) AccentBlue else BorderColor),
                    modifier = Modifier
                        .weight(1f)
                        .height(72.dp)
                        .testTag("theme_option_system")
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BrightnessAuto,
                            contentDescription = "System Auto Theme",
                            tint = if (isSystemSelected) AccentBlue else TextSecondaryColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "System",
                            color = if (isSystemSelected) AccentBlue else TextPrimaryColor,
                            fontSize = 12.sp,
                            fontWeight = if (isSystemSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Safiri App Identity & Brand Showcase Card
        SafiriCard(testTag = "app_brand_card") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Image(
                    painter = painterResource(id = com.example.R.drawable.img_app_logo),
                    contentDescription = "Safiri Brand Logo",
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Crop
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Safiri Transit",
                            color = TextPrimaryColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        SafiriTag(text = "v${com.example.BuildConfig.VERSION_NAME}", color = GreenAccent)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Smart School Transport & Multi-Modal Transit • Nairobi, KE",
                        color = TextSecondaryColor,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        SafiriCard(testTag = "parent_privacy_account_card") {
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
                    .testTag("parent_privacy_info_button"),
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
                    .testTag("parent_delete_account_button"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.DeleteForever, contentDescription = "Delete Account", tint = RedAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete Account", color = RedAccent, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = { viewModel.signOut() },
            colors = ButtonDefaults.buttonColors(containerColor = RedAccent),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("sign_out_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Sign Out", fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(40.dp))
    }

    if (showEditProfileDialog) {
        var tempName by remember(parentName) { mutableStateOf(parentName) }
        var tempPhone by remember(parentPhone) { mutableStateOf(parentPhone) }

        AlertDialog(
            onDismissRequest = { showEditProfileDialog = false },
            containerColor = SurfaceColor,
            title = {
                Text(
                    text = "EDIT PROFILE INFORMATION",
                    color = TextPrimaryColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Parent Full Name", color = TextSecondaryColor, fontSize = 12.sp)
                    TextField(
                        value = tempName,
                        onValueChange = { tempName = it },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Surface3Color,
                            unfocusedContainerColor = Surface3Color,
                            focusedTextColor = TextPrimaryColor,
                            unfocusedTextColor = TextPrimaryColor,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    )
                    Text("Contact Phone", color = TextSecondaryColor, fontSize = 12.sp)
                    TextField(
                        value = tempPhone,
                        onValueChange = { tempPhone = it },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Surface3Color,
                            unfocusedContainerColor = Surface3Color,
                            focusedTextColor = TextPrimaryColor,
                            unfocusedTextColor = TextPrimaryColor,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedName = tempName.trim().ifBlank { parentName }
                        val trimmedPhone = tempPhone.trim()
                        parentName = trimmedName
                        parentPhone = trimmedPhone
                        viewModel.updateParentProfile(trimmedName, trimmedPhone)
                        showEditProfileDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text("Save Changes", color = BackgroundColor, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditProfileDialog = false }) {
                    Text("Cancel", color = TextSecondaryColor)
                }
            }
        )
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
                        text = "• Parent & Student Profile: Your contact details and linked student pickup stop are used exclusively for school shuttle coordination.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Text(
                        text = "• Notifications & AI Assistant: Push notification tokens deliver boarding/SOS alerts. Prompts submitted to the AI Assistant are sent only when you ask a question.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Text(
                        text = "• Data Control: Edit your details above or permanently delete your account and local preferences at any time.",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showPrivacyDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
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
            modifier = Modifier.testTag("parent_delete_account_confirm_dialog"),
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
                    text = "This permanently deletes your Safiri login account, profile record, notification tokens, and saved preferences on this device. School-managed student roster records can be removed by contacting your school administrator.",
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

// ==========================================
// ADDITIONAL REUSABLE VIEWS
// ==========================================
@Composable
fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Surface3Color)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = label, color = TextTertiaryColor, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = value, color = TextPrimaryColor, fontSize = 15.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
fun ScheduleRow(time: String, label: String, status: String, color: Color, active: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Dot indicator
        Box(
            modifier = Modifier
                .size(if (active) 12.dp else 8.dp)
                .clip(CircleShape)
                .background(if (active) color else color.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            if (active) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(text = time, color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(text = label, color = TextSecondaryColor, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
        }

        SafiriTag(text = status, color = color)
    }
}

@Composable
fun TripHistoryRow(date: String, duration: String, delay: String, color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(text = date, color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(text = duration, color = TextSecondaryColor, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
        }
        SafiriTag(text = delay, color = color)
    }
}

@Composable
fun ParentSOSAlertCard(viewModel: AppViewModel) {
    val sosActive by viewModel.sosActive.collectAsState()
    if (sosActive) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(RedAccent.copy(alpha = 0.2f))
                .border(2.dp, RedAccent, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = "Emergency", tint = RedAccent, modifier = Modifier.size(24.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "CRITICAL EMERGENCY SOS ACTIVE",
                    color = RedAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "An emergency alert is active. Contact emergency services and school dispatch for urgent assistance.",
                color = TextPrimaryColor,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
fun ParentChildrenSyncCard(viewModel: AppViewModel) {
    val students by viewModel.students.collectAsState()
    val currentUserEmail by viewModel.currentUser.collectAsState()
    val currentUserName by viewModel.currentUserName.collectAsState()

    val parentStudentLinks by viewModel.parentStudentLinks.collectAsState()
    val currentChild by viewModel.currentChild.collectAsState()

    // Filter children strictly for this parent - NEVER show other parents' kids!
    val parentChildren = remember(students, currentUserEmail, currentUserName, parentStudentLinks, currentChild) {
        // Release rosters are already scoped to the authenticated guardian UID.
        if (!com.example.BuildConfig.DEBUG) return@remember students
        val list = students.filter { st ->
            (currentUserEmail != null && st.parentEmail.equals(currentUserEmail, ignoreCase = true)) ||
            (currentUserName.isNotBlank() && st.parentName.contains(currentUserName, ignoreCase = true)) ||
            parentStudentLinks.any { it.parentId.equals(currentUserEmail, ignoreCase = true) && it.studentId == st.id }
        }
        if (list.isNotEmpty()) {
            list
        } else if (currentChild != null && (currentUserEmail == null || currentChild?.parentEmail.equals(currentUserEmail, ignoreCase = true) || currentUserEmail.equals("parent@safiri.co.ke", ignoreCase = true))) {
            listOf(currentChild!!)
        } else {
            emptyList()
        }
    }

    var showAbsentDialogForStudent by remember { mutableStateOf<Student?>(null) }
    var absentReasonInput by remember { mutableStateOf("Medical appointment") }

    var showNoteDialogForStudent by remember { mutableStateOf<Student?>(null) }
    var noteInput by remember { mutableStateOf("") }

    val context = LocalContext.current
    var showLinkChildDialog by remember { mutableStateOf(false) }
    var showJoinSchoolDialog by remember { mutableStateOf(false) }
    var joinedSchoolNotice by remember { mutableStateOf("") }

    SafiriCard(testTag = "parent_children_card") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "MY CHILDREN & LIVE BOARDING SYNC",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = "Real-time sync with Driver & Admin",
                    color = TextSecondaryColor,
                    fontSize = 11.sp
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SafiriTag(text = "Connected", color = GreenAccent)
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = { showLinkChildDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("link_child_button"),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Link", modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Link Child", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (parentChildren.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "No child currently linked to your profile",
                    color = TextSecondaryColor,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Click 'Link Child' above to connect your student",
                    color = TextTertiaryColor,
                    fontSize = 11.sp
                )
            }
        } else {
            parentChildren.forEach { child ->
            val statusColor = when (child.status) {
                StudentStatus.BOARDED -> GreenAccent
                StudentStatus.DROPPED_OFF -> AccentBlue
                StudentStatus.ABSENT -> RedAccent
                StudentStatus.NOT_BOARDED -> AmberAccent
            }
            val statusLabel = when (child.status) {
                StudentStatus.BOARDED -> "ON BUS (${child.boardedTime ?: "time unavailable"})"
                StudentStatus.DROPPED_OFF -> "ARRIVED AT SCHOOL"
                StudentStatus.ABSENT -> "MARKED ABSENT TODAY"
                StudentStatus.NOT_BOARDED -> "WAITING AT STOP"
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Surface3Color)
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(child.avatarColor.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = child.initials, color = child.avatarColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(text = child.name, color = TextPrimaryColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(text = "Bus ${child.assignedBusPlate} • ${child.assignedDriverName}", color = TextSecondaryColor, fontSize = 11.sp)
                            Text(text = "Linked Parent: ${child.parentName} (${child.parentEmail})", color = GreenAccent, fontSize = 10.sp)
                        }
                    }
                    SafiriTag(text = statusLabel, color = statusColor)
                }

                if (!child.parentNote.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Note to driver: \"${child.parentNote}\"",
                        color = AmberAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (!child.absentReason.isNullOrBlank() && child.status == StudentStatus.ABSENT) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Absent Reason: ${child.absentReason}",
                        color = RedAccent,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = {
                            showNoteDialogForStudent = child
                            noteInput = child.parentNote ?: ""
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Filled.EditNote, contentDescription = "Note", modifier = Modifier.size(14.dp), tint = AccentBlue)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Note to Driver", fontSize = 10.sp, color = AccentBlue)
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(
                        enabled = child.status.allowsParentAttendance(),
                        onClick = {
                            showAbsentDialogForStudent = child
                            absentReasonInput = child.absentReason ?: "Medical appointment"
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (child.status == StudentStatus.ABSENT) RedAccent.copy(alpha = 0.3f) else RedAccent),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(if (child.status == StudentStatus.ABSENT) "Edit Absence" else "Mark Absent", fontSize = 10.sp, color = BackgroundColor, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    }

    // Dialog for Marking Absent
    val selectedChild = parentChildren.find { it.id == showAbsentDialogForStudent?.id }
    LaunchedEffect(selectedChild?.id, selectedChild?.status) {
        if (selectedChild?.status?.allowsParentAttendance() != true) showAbsentDialogForStudent = null
    }
    selectedChild?.takeIf { it.status.allowsParentAttendance() }?.let { child ->
        AlertDialog(
            onDismissRequest = { showAbsentDialogForStudent = null },
            title = { Text("Mark ${child.name} Absent Today", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimaryColor) },
            text = {
                Column {
                    Text("The school and assigned driver can see the absence after it is saved.", fontSize = 12.sp, color = TextSecondaryColor)
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = absentReasonInput,
                        onValueChange = { absentReasonInput = it.take(200) },
                        label = { Text("Reason for absence") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setStudentAbsentByParent(child.id, absentReasonInput)
                        showAbsentDialogForStudent = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RedAccent)
                ) {
                    Text("Confirm Absence", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAbsentDialogForStudent = null }) {
                    Text("Cancel", color = TextSecondaryColor)
                }
            },
            containerColor = SurfaceColor
        )
    }

    // Dialog for Parent Note
    showNoteDialogForStudent?.let { child ->
        AlertDialog(
            onDismissRequest = { showNoteDialogForStudent = null },
            title = { Text("Note for Driver ${child.assignedDriverName}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimaryColor) },
            text = {
                Column {
                    Text("Send a quick note regarding ${child.name} for Bus ${child.assignedBusPlate}.", fontSize = 12.sp, color = TextSecondaryColor)
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("e.g. Will arrive 3 mins late at Kilimani Stop") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addParentNoteForDriver(child.id, noteInput)
                        showNoteDialogForStudent = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text("Send Note", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialogForStudent = null }) {
                    Text("Cancel", color = TextSecondaryColor)
                }
            },
            containerColor = SurfaceColor
        )
    }

    // Dialog for Linking a Child to Parent Profile
    if (showLinkChildDialog) {
        AlertDialog(
            onDismissRequest = { showLinkChildDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PersonAdd, contentDescription = "Link Child", tint = AccentBlue)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Link Child to Your Profile", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimaryColor)
                }
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Select any student registered in the school system to link to your parent account ($currentUserName):",
                        fontSize = 12.sp,
                        color = TextSecondaryColor
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    students.forEach { st ->
                        val isAlreadyLinked = st.parentEmail.equals(currentUserEmail ?: "", ignoreCase = true) ||
                                st.parentName.contains(currentUserName, ignoreCase = true) ||
                                parentChildren.any { it.id == st.id }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Surface3Color)
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = TextPrimaryColor)
                                Text("Bus: ${st.assignedBusPlate} • Stop: ${st.pickupStop}", fontSize = 10.sp, color = TextSecondaryColor)
                                Text("Current Parent: ${st.parentName}", fontSize = 10.sp, color = TextTertiaryColor)
                            }
                            if (isAlreadyLinked) {
                                SafiriTag(text = "Linked ✓", color = GreenAccent)
                            } else {
                                Button(
                                    onClick = {
                                        viewModel.linkChildToCurrentParent(st.id)
                                        showLinkChildDialog = false
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text("Link Child", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showLinkChildDialog = false }) {
                    Text("Close", color = TextSecondaryColor)
                }
            },
            containerColor = SurfaceColor
        )
    }

    Spacer(modifier = Modifier.height(10.dp))
    OutlinedButton(
        onClick = { showJoinSchoolDialog = true },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("open_join_school_button"),
        shape = RoundedCornerShape(10.dp)
    ) {
        Text("Join a school with code", color = AccentBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
    if (joinedSchoolNotice.isNotBlank()) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(joinedSchoolNotice, color = GreenAccent, fontSize = 11.sp)
    }

    if (showJoinSchoolDialog) {
        JoinSchoolDialog(
            parentName = currentUserName,
            parentEmail = currentUserEmail.orEmpty(),
            onDismiss = { showJoinSchoolDialog = false },
            onJoined = { info, studentName, _, _ ->
                showJoinSchoolDialog = false
                joinedSchoolNotice = "Joined ${info.schoolName} for $studentName."
                Toast.makeText(context, "Joined ${info.schoolName}!", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
fun ParentDriverMessageCard(viewModel: AppViewModel) {
    val messages by viewModel.interportalMessages.collectAsState()
    val currentUserName by viewModel.currentUserName.collectAsState()
    val currentChild by viewModel.currentChild.collectAsState()
    val assignedBusPlate = currentChild?.assignedBusPlate?.takeIf { it.isNotBlank() }
    var messageText by remember { mutableStateOf("") }

    SafiriCard(testTag = "parent_driver_messages") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Forum, contentDescription = "Messages", tint = AccentBlue, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "DRIVER & ADMIN MESSAGES",
                    color = TextPrimaryColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            SafiriTag(text = "${messages.size} Messages", color = AccentBlue)
        }

        Spacer(modifier = Modifier.height(10.dp))

        messages.take(4).forEach { msg ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Surface3Color)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = msg.senderName, color = TextPrimaryColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(text = msg.timestamp, color = TextTertiaryColor, fontSize = 9.sp)
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = msg.content, color = TextSecondaryColor, fontSize = 11.sp)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = messageText,
                onValueChange = { messageText = it },
                placeholder = {
                    Text(
                        if (assignedBusPlate != null) "Message your driver or admin..."
                        else "Link a child with an assigned bus to message their driver",
                        fontSize = 11.sp
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                singleLine = true,
                enabled = assignedBusPlate != null
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    if (messageText.isNotBlank() && assignedBusPlate != null) {
                        viewModel.sendInterportalMessage(
                            senderName = "$currentUserName (Parent)",
                            senderRole = "PARENT",
                            recipientRole = "DRIVER",
                            targetBusPlate = assignedBusPlate,
                            content = messageText,
                            studentId = currentChild?.id
                        )
                        messageText = ""
                    }
                },
                enabled = assignedBusPlate != null,
                modifier = Modifier.height(40.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Filled.Send, contentDescription = "Send", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun ChildSpecificGreetingCard(
    child: Student?,
    parentName: String,
    etaMinutes: Int,
    viewModel: AppViewModel
) {
    if (child == null) return

    val childName = child.name
    val parentFirstName = parentName.split(" ").firstOrNull() ?: parentName
    val busPlate = child.assignedBusPlate
    val hasAssignedBus = busPlate.isNotBlank()
    val grade = child.classGrade.ifBlank { "Grade not set" }
    val school = child.schoolName.ifBlank { "School not set" }
    val pickupStop = child.pickupStop.ifBlank { "Assigned stop not set" }
    val greeting = if (!hasAssignedBus) {
        "$childName is awaiting a route assignment"
    } else {
        when (child.status) {
            StudentStatus.BOARDED -> "$childName is on the way"
            StudentStatus.DROPPED_OFF -> "$childName arrived at school"
            StudentStatus.ABSENT -> "$childName is marked absent"
            StudentStatus.NOT_BOARDED -> "$childName is waiting for the bus"
        }
    }

    SafiriCard(testTag = "child_greeting_card") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background((child?.avatarColor ?: AccentBlue).copy(alpha = 0.2f))
                        .border(2.dp, child?.avatarColor ?: AccentBlue, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = child?.initials ?: "LO",
                        color = child?.avatarColor ?: AccentBlue,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Good morning, $parentFirstName",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = greeting,
                        color = TextPrimaryColor,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            IconButton(
                onClick = { viewModel.signOut() },
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Surface3Color)
                    .size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ExitToApp,
                    contentDescription = "Sign Out",
                    tint = RedAccent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Student & Bus Info Pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Surface3Color)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (hasAssignedBus) "Bus $busPlate" else "Bus assignment pending",
                    color = AccentBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Surface3Color)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "$grade • $school",
                    color = TextSecondaryColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Live Boarding Status Badge
        val (statusText, statusColor) = if (!hasAssignedBus) {
            Pair("Route assignment pending", TextTertiaryColor)
        } else {
            when (child.status) {
                StudentStatus.BOARDED -> Pair("Boarded at $pickupStop • ${child.boardedTime ?: "Time not recorded"}", GreenAccent)
                StudentStatus.DROPPED_OFF -> Pair("Arrived safely at $school", AccentBlue)
                StudentStatus.ABSENT -> Pair("Marked ABSENT today", RedAccent)
                else -> Pair("Waiting for Bus at $pickupStop • Pickup Soon", AmberAccent)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(statusColor.copy(alpha = 0.15f))
                .border(1.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (child?.status == StudentStatus.BOARDED || child?.status == StudentStatus.DROPPED_OFF) Icons.Filled.CheckCircle else Icons.Filled.Schedule,
                contentDescription = "Status",
                tint = statusColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "BOARDING STATUS",
                    color = statusColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = statusText,
                    color = TextPrimaryColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun ChildJourneyTimelineCard(
    child: Student?,
    events: List<JourneyEvent>,
    etaMinutes: Int
) {
    if (child == null) return

    val childName = child.name
    val school = child.schoolName.ifBlank { "school" }
    val stop = child.pickupStop.ifBlank { "assigned stop" }
    val isBoarded = child?.status == StudentStatus.BOARDED
    val isArrived = child?.status == StudentStatus.DROPPED_OFF
    val boardedTime = child.boardedTime ?: "Time not recorded"

    SafiriCard(testTag = "journey_timeline_card") {
        Text(
            text = "${childName.uppercase()}'S JOURNEY TIMELINE",
            color = TextTertiaryColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp
        )
        Spacer(modifier = Modifier.height(14.dp))

        // Step 1: Boarded
        TimelineRow(
            title = "1. Boarded Bus",
            subtitle = if (isBoarded || isArrived) "Boarded at $stop • $boardedTime" else "Waiting at $stop",
            isCompleted = isBoarded || isArrived,
            isActive = child?.status == StudentStatus.NOT_BOARDED,
            timeStr = if (isBoarded || isArrived) boardedTime else "Scheduled 07:10 AM"
        )

        // Step 2: En Route
        TimelineRow(
            title = "2. En Route to School",
            subtitle = if (isArrived) "Route completed" else if (isBoarded) "In transit to $school" else "Pending boarding",
            isCompleted = isArrived,
            isActive = isBoarded,
            timeStr = if (isBoarded) "In Transit" else "Pending"
        )

        // Step 3: Arrived at School
        TimelineRow(
            title = "3. Arrived at $school",
            subtitle = if (isArrived) "Drop-off recorded" else if (etaMinutes > 0) "ETA ~$etaMinutes mins" else "Awaiting drop-off",
            isCompleted = isArrived,
            isActive = false,
            timeStr = if (isArrived) "07:35 AM" else "Est. 07:35 AM",
            isLast = true
        )
    }
}

@Composable
fun TimelineRow(
    title: String,
    subtitle: String,
    isCompleted: Boolean,
    isActive: Boolean,
    timeStr: String,
    isLast: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(end = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isCompleted -> GreenAccent
                            isActive -> AccentBlue
                            else -> Surface3Color
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isCompleted) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Done",
                        tint = BackgroundColor,
                        modifier = Modifier.size(14.dp)
                    )
                } else if (isActive) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(BackgroundColor)
                    )
                }
            }

            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(36.dp)
                        .background(if (isCompleted) GreenAccent else Surface3Color)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = if (isCompleted || isActive) TextPrimaryColor else TextSecondaryColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = timeStr,
                    color = if (isCompleted) GreenAccent else if (isActive) AccentBlue else TextTertiaryColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = subtitle,
                color = TextSecondaryColor,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
fun ChildActivityFeedCard(
    child: Student?,
    events: List<JourneyEvent>
) {
    val childName = child?.name ?: "Child"
    val studentEvents = events.filter { child == null || it.studentId == child.id }

    SafiriCard(testTag = "child_activity_feed_card") {
        Text(
            text = "${childName.uppercase()}'S ACTIVITY TODAY",
            color = TextTertiaryColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (studentEvents.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No activity yet today",
                    color = TextTertiaryColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        } else {
            studentEvents.take(5).forEach { ev ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Surface3Color)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (icon, tint) = when (ev.eventType) {
                        JourneyEventType.BOARDED -> Pair(Icons.Filled.DirectionsBus, GreenAccent)
                        JourneyEventType.ARRIVED_SCHOOL -> Pair(Icons.Filled.School, AccentBlue)
                        JourneyEventType.ALIGHTED -> Pair(Icons.Filled.Home, PurpleAccent)
                        else -> Pair(Icons.Filled.AltRoute, AmberAccent)
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(tint.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(imageVector = icon, contentDescription = "Event", tint = tint, modifier = Modifier.size(18.dp))
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ev.notes ?: "Activity recorded at ${ev.stopName}",
                            color = TextPrimaryColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${ev.stopName} • Bus ${ev.busPlate}",
                            color = TextSecondaryColor,
                            fontSize = 10.sp
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = ev.timestamp,
                            color = TextSecondaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        SafiriTag(
                            text = when (ev.eventType) {
                                JourneyEventType.BOARDED -> "Boarded"
                                JourneyEventType.ARRIVED_SCHOOL -> "Arrived"
                                JourneyEventType.ALIGHTED -> "Alighted"
                                else -> "En Route"
                            },
                            color = tint
                        )
                    }
                }
            }
        }
    }
}
