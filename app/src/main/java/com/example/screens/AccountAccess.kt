package com.example.screens

import android.util.Patterns
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.example.models.UserRole
import com.example.ui.theme.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException

private enum class AccessAction(val label: String) {
    ACTIVATE("Activate Account"), RESET("Forgot Password"),
    INVITE("Invite Driver"), CODE("School Code")
}

private fun requestAccess(action: String, fields: Map<String, String> = emptyMap(),
                          result: (Map<*, *>?, String?) -> Unit) {
    val call = runCatching {
        FirebaseFunctions.getInstance("us-central1").getHttpsCallable("staffAccess")
            .call(fields + ("action" to action))
    }.getOrNull()
    if (call == null) {
        result(null, "School services are unavailable in this build.")
        return
    }
    call.addOnCompleteListener { task ->
        val data = if (task.isSuccessful) task.result.data as? Map<*, *> else null
        val failure = task.exception as? FirebaseFunctionsException
        val reason = when (failure?.code) {
            FirebaseFunctionsException.Code.INVALID_ARGUMENT,
            FirebaseFunctionsException.Code.FAILED_PRECONDITION,
            FirebaseFunctionsException.Code.PERMISSION_DENIED,
            FirebaseFunctionsException.Code.NOT_FOUND -> failure?.message?.takeUnless { it == "NOT_FOUND" }
            FirebaseFunctionsException.Code.UNAUTHENTICATED -> "Access could not be verified. Check your app version and try again."
            else -> null
        }
        result(data, if (data != null) null else reason ?: "School services are unavailable. Please try again later.")
    }
}

private fun sendSetupLink(address: String, callback: (Boolean) -> Unit) {
    val task = runCatching { FirebaseAuth.getInstance().sendPasswordResetEmail(address) }.getOrNull()
    if (task == null) callback(false)
    else task.addOnCompleteListener {
        callback(it.isSuccessful || it.exception is FirebaseAuthInvalidUserException)
    }
}

@Composable
internal fun StaffActivation(role: UserRole, email: String) {
    var show by remember(role) { mutableStateOf(false) }
    Text(if (role == UserRole.DRIVER) "Use the email your school invited to set your driver password."
         else "Already invited by a school? Set your administrator password.", color = TextSecondaryColor)
    OutlinedButton(onClick = { show = true },
        modifier = Modifier.fillMaxWidth().testTag("activate_account")) {
        Text(AccessAction.ACTIVATE.label, color = AccentBlue)
    }
    if (show) AccessDialog(AccessAction.ACTIVATE, email) { show = false }
}

@Composable
internal fun LoginHelp(role: UserRole, email: String) {
    var active by remember(role) { mutableStateOf<AccessAction?>(null) }
    if (role != UserRole.PARENT) StaffActivation(role, email)
    TextButton(onClick = { active = AccessAction.RESET },
        modifier = Modifier.fillMaxWidth().testTag("forgot_password")) {
        Text("Forgot Password?", color = AccentBlue)
    }
    active?.let { AccessDialog(it, email) { active = null } }
}

@Composable
internal fun StaffManagement(drivers: Boolean) {
    var active by remember { mutableStateOf<AccessAction?>(null) }
    if (drivers) {
        Button(onClick = { active = AccessAction.INVITE }, modifier = Modifier.fillMaxWidth().testTag("invite_driver")) {
            Text(AccessAction.INVITE.label)
        }
    } else {
        OutlinedButton(onClick = { active = AccessAction.CODE }, modifier = Modifier.fillMaxWidth()) {
            Text("View Parent School Code", color = AccentBlue)
        }
    }
    Spacer(Modifier.height(12.dp))
    active?.let { AccessDialog(it, "") { active = null } }
}

@Composable
internal fun ParentSchoolLookup(onFound: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    OutlinedTextField(value = code, onValueChange = { code = it.take(16).uppercase(); notice = "" },
        enabled = !busy, label = { Text("School code (optional)") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("parent_school_code"),
        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextPrimaryColor, unfocusedTextColor = TextPrimaryColor))
    TextButton(enabled = !busy && code.isNotBlank(), onClick = {
        busy = true
        requestAccess("resolve", mapOf("code" to code.trim())) { data, failure ->
            busy = false
            val school = data?.get("school") as? String
            if (school != null) onFound(school)
            notice = failure ?: school?.let { "School found: $it" } ?: "Check your school code."
        }
    }) { Text(if (busy) "Checking…" else "Find school", color = AccentBlue) }
    if (notice.isNotEmpty()) Text(notice, color = TextPrimaryColor)
}

@Composable
private fun AccessDialog(action: AccessAction, initialEmail: String, close: () -> Unit) {
    var email by remember { mutableStateOf(initialEmail) }
    var name by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val info = action == AccessAction.CODE
    val invite = action == AccessAction.INVITE
    fun finish(message: String, success: Boolean) {
        busy = false
        feedback = message
        done = success
    }
    fun submit(operation: String, fields: Map<String, String>) {
        busy = true
        feedback = ""
        requestAccess(operation, fields) { data, failure ->
            val recipient = data?.get("sendTo") as? String
            when {
                failure != null -> finish(failure, false)
                recipient != null -> sendSetupLink(recipient) { sent ->
                    finish(if (sent) "Account created. A password setup email was requested for $recipient."
                        else "Account created. Email delivery failed. Ask the recipient to use Activate Account.", true)
                }
                else -> finish(data?.get("message") as? String ?: "Complete.", true)
            }
        }
    }
    LaunchedEffect(action) {
        if (info) submit("school", emptyMap())
    }
    fun send() {
        val address = email.trim().lowercase()
        if (!Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            feedback = "Enter a valid email address."
            return
        }
        if (invite) {
            if (name.trim().length < 2 || detail.trim().length < 2) {
                feedback = "Complete all fields."
                return
            }
            submit("invite", mapOf("email" to address, "name" to name.trim(),
                "plate" to detail.trim()))
        } else {
            busy = true
            sendSetupLink(address) { sent ->
                finish(if (sent) "If the account is eligible, check your inbox and spam folder for a Firebase password reset link. Set your password, then sign in."
                    else "Could not request a link. Check your connection and try again later.", sent)
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(action.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!done && !info) {
                    Text(when (action) {
                        AccessAction.ACTIVATE -> "Already invited? Request a link to set your first password. This won’t create an account or change your role."
                        AccessAction.RESET -> "Enter your account email to reset your password."
                        else -> "Use a new staff email and an unassigned bus plate. This creates a driver account and sends a password setup link."
                    })
                    if (invite) OutlinedTextField(name, { name = it.take(100) }, enabled = !busy,
                        label = { Text("Driver name") }, singleLine = true)
                    OutlinedTextField(email, { email = it.take(254) }, enabled = !busy, label = { Text("Email address") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    if (invite) OutlinedTextField(detail, { detail = it.take(24) },
                        enabled = !busy, label = { Text("Bus plate") }, singleLine = true)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (feedback.isNotBlank()) Text(feedback)
            }
        },
        confirmButton = {
            if (!done && !info) Button(enabled = !busy, onClick = { send() }) {
                Text(if (invite) "Send invitation" else "Send link")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(if (done || info) "Close" else "Cancel") } }
    )
}
