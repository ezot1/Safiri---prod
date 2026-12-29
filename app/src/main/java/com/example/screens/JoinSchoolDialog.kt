package com.example.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.database.SchoolCodeInfo
import com.example.database.SchoolStopRecord
import com.example.database.SchoolWorkspaceRepository
import com.example.ui.theme.*
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

@Composable
internal fun JoinSchoolDialog(
    parentName: String,
    parentEmail: String,
    onDismiss: () -> Unit,
    onJoined: (SchoolCodeInfo, String, String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember(context) { SchoolWorkspaceRepository(context) }

    var codeInput by remember { mutableStateOf("") }
    var matchedSchool by remember { mutableStateOf<SchoolCodeInfo?>(null) }
    var studentName by remember { mutableStateOf("") }
    var studentGrade by remember { mutableStateOf("") }
    var stopName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = SurfaceColor,
        title = {
            Text(
                "Join school with code",
                color = TextPrimaryColor,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Enter the 6–8 character code from your school to connect your child safely.",
                    color = TextSecondaryColor,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = {
                        codeInput = it.filter(Char::isLetterOrDigit).take(8).uppercase()
                        matchedSchool = null
                        feedback = ""
                    },
                    enabled = !busy,
                    singleLine = true,
                    label = { Text("School code") },
                    modifier = Modifier.fillMaxWidth().testTag("join_school_code_input")
                )
                OutlinedButton(
                    enabled = !busy && codeInput.length >= 6,
                    onClick = {
                        busy = true
                        feedback = ""
                        scope.launch {
                            repo.lookupSchoolByCode(codeInput)
                                .onSuccess { info ->
                                    matchedSchool = info
                                    if (info == null) {
                                        feedback = "No active school found for code $codeInput."
                                    } else {
                                        feedback = "Found ${info.schoolName}."
                                    }
                                }
                                .onFailure { err ->
                                    feedback = err.message ?: "Could not verify school code."
                                }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("lookup_school_code_button")
                ) {
                    Text(if (busy && matchedSchool == null) "Checking…" else "Find school", color = AccentBlue)
                }

                if (matchedSchool != null) {
                    Text(
                        matchedSchool!!.schoolName,
                        color = GreenAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = studentName,
                        onValueChange = { studentName = it.take(100) },
                        enabled = !busy,
                        singleLine = true,
                        label = { Text("Child's full name") },
                        modifier = Modifier.fillMaxWidth().testTag("join_school_student_name")
                    )
                    OutlinedTextField(
                        value = studentGrade,
                        onValueChange = { studentGrade = it.take(40) },
                        enabled = !busy,
                        singleLine = true,
                        label = { Text("Grade / class") },
                        modifier = Modifier.fillMaxWidth().testTag("join_school_student_grade")
                    )
                    OutlinedTextField(
                        value = stopName,
                        onValueChange = { stopName = it.take(120) },
                        enabled = !busy,
                        singleLine = true,
                        label = { Text("Preferred pickup stop") },
                        modifier = Modifier.fillMaxWidth().testTag("join_school_stop_name")
                    )
                }

                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (feedback.isNotBlank()) {
                    Text(feedback, color = if (matchedSchool != null) GreenAccent else AmberAccent, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (matchedSchool != null) {
                Button(
                    enabled = !busy && studentName.trim().isNotEmpty(),
                    onClick = {
                        val user = FirebaseAuth.getInstance().currentUser
                        if (user == null) {
                            feedback = "Sign in to join a school."
                            return@Button
                        }
                        busy = true
                        scope.launch {
                            repo.joinSchoolByCode(
                                schoolInfo = matchedSchool!!,
                                parentUid = user.uid,
                                parentName = parentName,
                                email = parentEmail.ifBlank { user.email.orEmpty() },
                                studentName = studentName,
                                studentGrade = studentGrade,
                                stopName = stopName
                            ).onSuccess {
                                onJoined(
                                    matchedSchool!!,
                                    studentName.trim(),
                                    studentGrade.trim(),
                                    stopName.trim()
                                )
                            }.onFailure { err ->
                                feedback = err.message ?: "Could not join school. Try again."
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_join_school_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)
                ) {
                    Text("Join school", color = BackgroundColor, fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel", color = TextSecondaryColor)
            }
        }
    )
}
