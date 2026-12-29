package com.example.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import com.example.viewmodel.EnrollmentState
import com.example.viewmodel.SchoolDetails
import com.example.viewmodel.SchoolEnrollment

@Composable
internal fun SchoolEntryButton(open: () -> Unit) {
    OutlinedButton(onClick = open, modifier = Modifier.fillMaxWidth().testTag("open_school")) {
        Text("Register or open a school", color = AccentBlue)
    }
}

@Composable
internal fun AccountActions(state: EnrollmentState, enrollment: SchoolEnrollment) {
    var dialog by remember(state.uid) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
        if (!state.verified) {
            TextButton(onClick = { dialog = true }, modifier = Modifier.testTag("verify_email")) {
                Text(if (state.cooldown > 0) "Check email" else "Verify email", color = AccentBlue)
            }
        }
        TextButton(onClick = enrollment::show, enabled = !state.busy) {
            Text("My school", color = AccentBlue)
        }
    }
    if (dialog) AlertDialog(
        onDismissRequest = { dialog = false },
        title = { Text(if (state.verified) "Email verified" else "Verify your email") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(state.email)
                if (!state.verified) VerificationControls(state, { enrollment.sendVerification() }, enrollment::refresh)
                if (state.notice.isNotEmpty() && !state.verified) Text(state.notice)
            }
        },
        confirmButton = { TextButton(onClick = { dialog = false }) { Text("Close") } }
    )
}

@Composable
internal fun VerificationControls(state: EnrollmentState, send: () -> Unit, check: () -> Unit) {
    Text("Open the verification link in your email, then return to Safiri.")
    Button(onClick = check, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("check_email")) {
        Text("Check verification")
    }
    OutlinedButton(onClick = send, enabled = !state.busy && state.cooldown == 0,
        modifier = Modifier.fillMaxWidth().testTag("send_verification")) {
        Text(if (state.cooldown > 0) "Resend in ${state.cooldown}s" else "Send verification link")
    }
}

@Composable
internal fun SchoolPortal(
    state: EnrollmentState, enrollment: SchoolEnrollment, hasPortal: Boolean,
    onSignOut: () -> Unit, modifier: Modifier
) {
    val canReturn = hasPortal || state.uid == null
    val leave = if (canReturn) enrollment::hide else onSignOut
    BackHandler(enabled = canReturn) { if (!state.busy) enrollment.hide() }
    Surface(modifier.fillMaxSize(), color = BackgroundColor, contentColor = TextPrimaryColor) {
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TextButton(onClick = leave, enabled = !state.busy) {
                Text(if (canReturn) "Back" else "Sign out", color = AccentBlue)
            }
            Text("Safiri schools", style = MaterialTheme.typography.headlineMedium)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.notice.isNotBlank()) Text(state.notice, color = TextPrimaryColor)
            if (state.uid == null) {
                var email by rememberSaveable { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                Text("Use the same email if you already submitted a school request. Each verified account can open one private school.")
                OutlinedTextField(email, { email = it.take(254) }, singleLine = true, enabled = !state.busy,
                    label = { Text("Email address") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(password, { password = it }, singleLine = true, enabled = !state.busy,
                    label = { Text("Password (8+ characters)") },
                    modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button(enabled = !state.busy, onClick = { enrollment.createAccount(email, password) },
                    modifier = Modifier.fillMaxWidth().testTag("school_auth")) {
                    Text("Create account & send link")
                }
                TextButton(onClick = enrollment::hide, enabled = !state.busy) {
                    Text("Already have an account? Sign in", color = AccentBlue)
                }
            } else {
                Text(state.email, color = TextSecondaryColor)
                if (!state.verified) {
                    VerificationControls(state, { enrollment.sendVerification() }, enrollment::refresh)
                } else if (state.loaded) {
                    if (state.email == "info@veritasglobaladvisory.org") SchoolReview()
                    key(state.uid, state.school, state.application) {
                        SchoolForm(state, enrollment::save)
                    }
                    if (state.school != null) {
                        HorizontalDivider(color = BorderColor, modifier = Modifier.padding(vertical = 8.dp))
                        key(state.uid, state.school) {
                            SchoolCheck(state.uid) {
                                SchoolWorkspaceSection(schoolUid = state.uid, schoolName = state.school.name)
                            }
                        }
                    }
                }
                if (state.verified && !state.busy) {
                    TextButton(onClick = enrollment::refresh) { Text("Refresh", color = AccentBlue) }
                }
            }
        }
    }
}

@Composable
internal fun SchoolForm(state: EnrollmentState, save: (String, String) -> Unit) {
    val school = state.school
    val initial = school ?: state.application
    var editing by remember { mutableStateOf(school == null) }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var admin by remember { mutableStateOf(initial?.administrator.orEmpty()) }
    if (school != null && !editing) {
        Text(school.name, style = MaterialTheme.typography.headlineSmall)
        Text("Administrator • " + school.administrator)
        Text("Private school", color = GreenAccent)
        Text("This school has its own profile. Students, drivers and routes from other schools stay separate.")
        OutlinedButton(enabled = !state.busy, onClick = { editing = true }) { Text("Edit school") }
        return
    }
    Text(when {
        school != null -> "Edit school details"
        state.application != null -> "We found a pending request for this email. Check the details before registering."
        else -> "Open an empty workspace now. School verification unlocks student and fleet records."
    })
    OutlinedTextField(name, { name = it.take(120) }, label = { Text("School name") },
        singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("school_name"))
    OutlinedTextField(admin, { admin = it.take(100) }, label = { Text("Administrator name") },
        singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("school_admin"))
    Button(enabled = !state.busy && SchoolDetails(name, admin).valid(), onClick = { save(name.trim(), admin.trim()) },
        modifier = Modifier.fillMaxWidth().testTag("save_school")) {
        Text(if (school == null) "Register school" else "Save changes")
    }
}
