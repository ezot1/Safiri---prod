package com.example.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.database.*
import com.example.ui.theme.*
import kotlinx.coroutines.launch

private enum class WorkspaceTab(val label: String) {
    BUSES("Buses"),
    DRIVERS("Drivers"),
    STOPS("Stops"),
    FAMILIES("Families")
}

@Composable
internal fun SchoolWorkspaceSection(
    schoolUid: String,
    schoolName: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val repo = remember(context) { SchoolWorkspaceRepository(context) }

    val joinCode by repo.observeJoinCode(schoolUid).collectAsState(initial = "")
    val buses by repo.observeBuses(schoolUid).collectAsState(initial = emptyList())
    val drivers by repo.observeDrivers(schoolUid).collectAsState(initial = emptyList())
    val stops by repo.observeStops(schoolUid).collectAsState(initial = emptyList())
    val members by repo.observeMembers(schoolUid).collectAsState(initial = emptyList())

    var activeTab by remember { mutableStateOf(WorkspaceTab.BUSES) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Parent Join Code Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceColor)
                .border(1.dp, BorderColor, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "PARENT JOIN CODE",
                        color = TextTertiaryColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        if (joinCode.isNotBlank()) joinCode else "Not generated yet",
                        color = if (joinCode.isNotBlank()) GreenAccent else TextSecondaryColor,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 2.sp
                    )
                }
                if (joinCode.isNotBlank()) {
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(joinCode))
                            feedback = "Join code $joinCode copied."
                        },
                        modifier = Modifier.testTag("copy_join_code_button")
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy school join code",
                            tint = AccentBlue
                        )
                    }
                }
            }
            if (joinCode.isBlank()) {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        feedback = ""
                        scope.launch {
                            repo.ensureJoinCode(schoolUid, schoolName)
                                .onSuccess { code -> feedback = "Join code $code created." }
                                .onFailure { err -> feedback = err.message ?: "Could not create join code." }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("generate_join_code_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text("Generate parent join code", color = BackgroundColor, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    "Share this code with parents so they can join $schoolName directly.",
                    color = TextSecondaryColor,
                    fontSize = 12.sp
                )
            }
        }

        // Section tabs
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WorkspaceTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val count = when (tab) {
                    WorkspaceTab.BUSES -> buses.size
                    WorkspaceTab.DRIVERS -> drivers.size
                    WorkspaceTab.STOPS -> stops.size
                    WorkspaceTab.FAMILIES -> members.size
                }
                FilterChip(
                    selected = selected,
                    onClick = { activeTab = tab; feedback = "" },
                    label = { Text("${tab.label} ($count)", fontSize = 11.sp, maxLines = 1) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("workspace_tab_${tab.name.lowercase()}")
                )
            }
        }

        if (feedback.isNotBlank()) {
            Text(feedback, color = AccentBlue, fontSize = 12.sp)
        }

        when (activeTab) {
            WorkspaceTab.BUSES -> SchoolBusesPane(
                buses = buses,
                busy = busy,
                onAdd = { plate, capacity ->
                    busy = true
                    scope.launch {
                        repo.addBus(schoolUid, plate, capacity)
                            .onSuccess { feedback = "Bus added." }
                            .onFailure { feedback = it.message ?: "Could not add bus." }
                        busy = false
                    }
                },
                onDelete = { bus ->
                    busy = true
                    scope.launch {
                        repo.deleteBus(schoolUid, bus.id)
                            .onSuccess { feedback = "Removed ${bus.plate}." }
                            .onFailure { feedback = it.message ?: "Could not remove bus." }
                        busy = false
                    }
                }
            )
            WorkspaceTab.DRIVERS -> SchoolDriversPane(
                drivers = drivers,
                busPlates = buses.map { it.plate },
                busy = busy,
                onAdd = { name, email, plate ->
                    busy = true
                    scope.launch {
                        repo.addDriver(schoolUid, name, email, plate)
                            .onSuccess { feedback = "Driver added." }
                            .onFailure { feedback = it.message ?: "Could not add driver." }
                        busy = false
                    }
                },
                onDelete = { drv ->
                    busy = true
                    scope.launch {
                        repo.deleteDriver(schoolUid, drv.id)
                            .onSuccess { feedback = "Removed ${drv.name}." }
                            .onFailure { feedback = it.message ?: "Could not remove driver." }
                        busy = false
                    }
                }
            )
            WorkspaceTab.STOPS -> SchoolStopsPane(
                stops = stops,
                busPlates = buses.map { it.plate },
                busy = busy,
                onAdd = { name, plate, order, lat, lng ->
                    busy = true
                    scope.launch {
                        repo.addStop(schoolUid, name, plate, order, lat, lng)
                            .onSuccess { feedback = "Stop added." }
                            .onFailure { feedback = it.message ?: "Could not add stop." }
                        busy = false
                    }
                },
                onDelete = { stop ->
                    busy = true
                    scope.launch {
                        repo.deleteStop(schoolUid, stop.id)
                            .onSuccess { feedback = "Removed ${stop.name}." }
                            .onFailure { feedback = it.message ?: "Could not remove stop." }
                        busy = false
                    }
                }
            )
            WorkspaceTab.FAMILIES -> SchoolFamiliesPane(
                members = members,
                busy = busy,
                onRemove = { member ->
                    busy = true
                    scope.launch {
                        repo.removeMember(schoolUid, member.uid)
                            .onSuccess { feedback = "Removed ${member.parentName}." }
                            .onFailure { feedback = it.message ?: "Could not remove family." }
                        busy = false
                    }
                }
            )
        }
    }
}

@Composable
private fun SchoolBusesPane(
    buses: List<SchoolBusRecord>,
    busy: Boolean,
    onAdd: (String, Int) -> Unit,
    onDelete: (SchoolBusRecord) -> Unit
) {
    var plate by remember { mutableStateOf("") }
    var capacity by remember { mutableStateOf("28") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = plate,
            onValueChange = { plate = it.take(24).uppercase() },
            label = { Text("Bus plate (e.g. KDG 101A)") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("school_bus_plate_input")
        )
        OutlinedTextField(
            value = capacity,
            onValueChange = { capacity = it.filter(Char::isDigit).take(3) },
            label = { Text("Seat capacity") },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("school_bus_capacity_input")
        )
        Button(
            enabled = !busy && plate.trim().length >= 2,
            onClick = {
                onAdd(plate.trim(), capacity.toIntOrNull() ?: 28)
                plate = ""
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("school_add_bus_button")
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add bus", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add bus")
        }

        if (buses.isEmpty()) {
            Text("No buses added yet.", color = TextSecondaryColor, fontSize = 12.sp)
        } else {
            buses.forEach { bus ->
                WorkspaceRowCard(
                    icon = Icons.Filled.DirectionsBus,
                    title = bus.plate,
                    subtitle = "${bus.capacity} seats • ${if (bus.active) "Active" else "Inactive"}",
                    deleteDescription = "Remove bus ${bus.plate}",
                    busy = busy,
                    onDelete = { onDelete(bus) }
                )
            }
        }
    }
}

@Composable
private fun SchoolDriversPane(
    drivers: List<SchoolDriverRecord>,
    busPlates: List<String>,
    busy: Boolean,
    onAdd: (String, String, String) -> Unit,
    onDelete: (SchoolDriverRecord) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var plate by remember { mutableStateOf(busPlates.firstOrNull().orEmpty()) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(100) },
            label = { Text("Driver full name") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("school_driver_name_input")
        )
        OutlinedTextField(
            value = email,
            onValueChange = { email = it.take(160) },
            label = { Text("Driver email") },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().testTag("school_driver_email_input")
        )
        OutlinedTextField(
            value = plate,
            onValueChange = { plate = it.take(24).uppercase() },
            label = { Text("Assigned bus plate (optional)") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("school_driver_plate_input")
        )
        Button(
            enabled = !busy && name.trim().length >= 2 && email.contains("@"),
            onClick = {
                onAdd(name.trim(), email.trim(), plate.trim())
                name = ""
                email = ""
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("school_add_driver_button")
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add driver", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add driver")
        }

        if (drivers.isEmpty()) {
            Text("No drivers added yet.", color = TextSecondaryColor, fontSize = 12.sp)
        } else {
            drivers.forEach { drv ->
                WorkspaceRowCard(
                    icon = Icons.Filled.Person,
                    title = drv.name,
                    subtitle = "${drv.email}${if (drv.busPlate.isNotBlank()) " • ${drv.busPlate}" else ""}",
                    deleteDescription = "Remove driver ${drv.name}",
                    busy = busy,
                    onDelete = { onDelete(drv) }
                )
            }
        }
    }
}

@Composable
private fun SchoolStopsPane(
    stops: List<SchoolStopRecord>,
    busPlates: List<String>,
    busy: Boolean,
    onAdd: (String, String, Int, Double?, Double?) -> Unit,
    onDelete: (SchoolStopRecord) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var plate by remember { mutableStateOf(busPlates.firstOrNull().orEmpty()) }
    var lat by remember { mutableStateOf("") }
    var lng by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(120) },
            label = { Text("Stop name (e.g. Westlands Stage)") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("school_stop_name_input")
        )
        OutlinedTextField(
            value = plate,
            onValueChange = { plate = it.take(24).uppercase() },
            label = { Text("Bus plate (optional)") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("school_stop_plate_input")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = lat,
                onValueChange = { lat = it.take(14) },
                label = { Text("Lat (optional)") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f).testTag("school_stop_lat_input")
            )
            OutlinedTextField(
                value = lng,
                onValueChange = { lng = it.take(14) },
                label = { Text("Lng (optional)") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f).testTag("school_stop_lng_input")
            )
        }
        Button(
            enabled = !busy && name.trim().length >= 2,
            onClick = {
                onAdd(
                    name.trim(),
                    plate.trim(),
                    stops.size + 1,
                    lat.toDoubleOrNull(),
                    lng.toDoubleOrNull()
                )
                name = ""
                lat = ""
                lng = ""
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("school_add_stop_button")
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add stop", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add stop")
        }

        if (stops.isEmpty()) {
            Text("No stops added yet.", color = TextSecondaryColor, fontSize = 12.sp)
        } else {
            stops.forEach { stop ->
                val coords = if (stop.lat != null && stop.lng != null) {
                    " • %.4f, %.4f".format(stop.lat, stop.lng)
                } else ""
                WorkspaceRowCard(
                    icon = Icons.Filled.LocationOn,
                    title = "${stop.order}. ${stop.name}",
                    subtitle = "${stop.busPlate.ifBlank { "Any bus" }}$coords",
                    deleteDescription = "Remove stop ${stop.name}",
                    busy = busy,
                    onDelete = { onDelete(stop) }
                )
            }
        }
    }
}

@Composable
private fun SchoolFamiliesPane(
    members: List<SchoolMemberRecord>,
    busy: Boolean,
    onRemove: (SchoolMemberRecord) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (members.isEmpty()) {
            Text(
                "No parents have joined with your school code yet.",
                color = TextSecondaryColor,
                fontSize = 12.sp
            )
        } else {
            members.forEach { member ->
                WorkspaceRowCard(
                    icon = Icons.Filled.Group,
                    title = "${member.studentName}${if (member.studentGrade.isNotBlank()) " (${member.studentGrade})" else ""}",
                    subtitle = "${member.parentName} • ${member.stopName.ifBlank { "No stop set" }}",
                    deleteDescription = "Remove family ${member.parentName}",
                    busy = busy,
                    onDelete = { onRemove(member) }
                )
            }
        }
    }
}

@Composable
private fun WorkspaceRowCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    deleteDescription: String,
    busy: Boolean,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Surface2Color)
            .border(1.dp, BorderColor, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = title, tint = AccentBlue, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextSecondaryColor, fontSize = 11.sp)
        }
        IconButton(onClick = onDelete, enabled = !busy) {
            Icon(Icons.Filled.Delete, contentDescription = deleteDescription, tint = RedAccent)
        }
    }
}
