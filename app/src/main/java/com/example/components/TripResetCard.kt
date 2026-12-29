package com.example.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.models.TripSession
import com.example.ui.theme.*

@Composable
fun TripResetCard(
    title: String,
    subtitle: String,
    allowIncludeAbsent: Boolean,
    resetCountProvider: (includeAbsent: Boolean) -> Int,
    onConfirmReset: (session: TripSession, includeAbsent: Boolean, onDone: (Boolean, String) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingSession by remember { mutableStateOf<TripSession?>(null) }
    var includeAbsent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    SafiriCard(modifier = modifier, testTag = "trip_reset_card") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Daily trip reset", tint = AccentBlue, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = TextSecondaryColor, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                enabled = !busy,
                onClick = { pendingSession = TripSession.MORNING; feedback = null },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("morning_reset_button"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.WbSunny, contentDescription = "Morning reset", tint = AmberAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Morning", color = TextPrimaryColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                enabled = !busy,
                onClick = { pendingSession = TripSession.AFTERNOON; feedback = null },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("afternoon_reset_button"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.WbTwilight, contentDescription = "Afternoon reset", tint = AccentBlue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Afternoon", color = TextPrimaryColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (busy) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        feedback?.let { (ok, msg) ->
            Spacer(Modifier.height(8.dp))
            Text(
                msg,
                color = if (ok) GreenAccent else RedAccent,
                fontSize = 12.sp
            )
        }
    }

    pendingSession?.let { session ->
        val affected = resetCountProvider(allowIncludeAbsent && includeAbsent)
        AlertDialog(
            onDismissRequest = { if (!busy) pendingSession = null },
            containerColor = SurfaceColor,
            title = {
                Text(
                    "Start ${session.label}?",
                    color = TextPrimaryColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (affected == 0) "All students are already waiting at stop."
                        else "This will reset $affected ${if (affected == 1) "student" else "students"} back to Waiting at Stop.",
                        color = TextSecondaryColor,
                        fontSize = 13.sp
                    )
                    if (allowIncludeAbsent) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = includeAbsent,
                                onCheckedChange = { includeAbsent = it },
                                modifier = Modifier.testTag("reset_include_absent_checkbox")
                            )
                            Text(
                                "Also clear absent flags",
                                color = TextPrimaryColor,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        val clearAbsent = allowIncludeAbsent && includeAbsent
                        onConfirmReset(session, clearAbsent) { ok, msg ->
                            busy = false
                            feedback = ok to msg
                            pendingSession = null
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_trip_reset_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text("Reset roster", color = BackgroundColor, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { pendingSession = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = TextSecondaryColor)
                }
            }
        )
    }
}
