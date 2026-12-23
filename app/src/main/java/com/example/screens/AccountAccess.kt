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
    ACTIVATE("Activate Account"), RESET("Forgot Password"), REQUEST("Request School Registration"),
    INVITE("Invite Driver"), REVIEW("Review School Requests"), CODE("School Code")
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
internal fun LoginHelp(role: UserRole, email: String) {
    var active by remember(role) { mutableStateOf<AccessAction?>(null) }
    if (role != UserRole.PARENT) {
        Text(if (role == UserRole.DRIVER) "Use the email your school invited."
             else "Use your approved school email.", color = TextSecondaryColor)
        OutlinedButton(onClick = { active = AccessAction.ACTIVATE },
            modifier = Modifier.fillMaxWidth().testTag("activate_account")) {
            Text(AccessAction.ACTIVATE.label, color = AccentBlue)
        }
    }
    TextButton(onClick = { active = AccessAction.RESET },
        modifier = Modifier.fillMaxWidth().testTag("forgot_password")) {
        Text("Forgot Password?", color = AccentBlue)
    }
    if (role == UserRole.ADMIN) {
        TextButton(onClick = { active = AccessAction.REQUEST },
            modifier = Modifier.fillMaxWidth().testTag("request_school")) {
            Text(AccessAction.REQUEST.label, color = AccentBlue)
        }
    }
    active?.let { AccessDialog(it, email) { active = null } }
}

@Composable
internal fun StaffManagement(drivers: Boolean, owner: Boolean = false) {
    var active by remember { mutableStateOf<AccessAction?>(null) }
    if (drivers) {
        Button(onClick = { active = AccessAction.INVITE }, modifier = Modifier.fillMaxWidth().testTag("invite_driver")) {
            Text(AccessAction.INVITE.label)
        }
    } else {
        OutlinedButton(onClick = { active = AccessAction.CODE }, modifier = Modifier.fillMaxWidth()) {
            Text("View Parent School Code", color = AccentBlue)
        }
        if (owner) {
            Button(onClick = { active = AccessAction.REVIEW }, modifier = Modifier.fillMaxWidth().testTag("review_schools")) {
                Text(AccessAction.REVIEW.label)
            }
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
    var queue by remember { mutableStateOf<List<Map<*, *>>>(emptyList()) }
    var selected by remember { mutableStateOf<Map<*, *>?>(null) }
    val review = action == AccessAction.REVIEW
    val info = action == AccessAction.CODE
    val invite = action == AccessAction.INVITE
    val request = action == AccessAction.REQUEST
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
                operation == "review" -> {
                    queue = (data?.get("items") as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty()
                    busy = false
                    if (queue.isEmpty()) feedback = "No pending school requests."
                }
                else -> finish(data?.get("message") as? String ?: "Complete.", true)
            }
        }
    }
    LaunchedEffect(action) {
        if (review || info) submit(if (review) "review" else "school", emptyMap())
    }
    fun send() {
        val address = email.trim().lowercase()
        if (!Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            feedback = "Enter a valid email address."
            return
        }
        if (invite || request) {
            if (name.trim().length < 2 || detail.trim().length < 2) {
                feedback = "Complete all fields."
                return
            }
            submit(if (invite) "invite" else "request", mapOf("email" to address, "name" to name.trim(),
                (if (invite) "plate" else "school") to detail.trim()))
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
                if (!done && !review && !info) {
                    Text(when (action) {
                        AccessAction.ACTIVATE -> "Already invited? Request a link to set your first password. This won’t create an account or change your role."
                        AccessAction.RESET -> "Enter your account email to reset your password."
                        AccessAction.REQUEST -> "A platform administrator must approve the school before you can activate your account."
                        else -> "Use a new staff email and an unassigned bus plate. This creates a driver account and sends a password setup link."
                    })
                    if (invite || request) OutlinedTextField(name, { name = it.take(100) }, enabled = !busy,
                        label = { Text(if (invite) "Driver name" else "Administrator name") }, singleLine = true)
                    OutlinedTextField(email, { email = it.take(254) }, enabled = !busy, label = { Text("Email address") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    if (invite || request) OutlinedTextField(detail, { detail = it.take(if (invite) 24 else 120) },
                        enabled = !busy, label = { Text(if (invite) "Bus plate" else "School name") }, singleLine = true)
                }
                if (review && !done) {
                    if (selected == null) queue.forEach { row ->
                        OutlinedButton(onClick = { selected = row; feedback = "" }, enabled = !busy) {
                            Text(listOf(row["school"], row["name"], row["email"]).joinToString("\n"))
                        }
                    }
                    selected?.let { row ->
                        Text(listOf(row["school"], row["name"], row["email"]).joinToString("\n"))
                        Text("Verify the requester independently. Approval grants access to all school data in this installation. Type the school name to confirm.")
                        OutlinedTextField(detail, { detail = it.take(120) }, enabled = !busy, label = { Text("Confirm school") })
                        Button(enabled = !busy && detail.trim() == row["school"], onClick = {
                            submit("approve", mapOf("id" to row["id"].toString(), "confirmSchool" to detail.trim()))
                        }) { Text("Approve and invite") }
                        TextButton(enabled = !busy, onClick = { submit("reject", mapOf("id" to row["id"].toString())) }) { Text("Decline request") }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (feedback.isNotBlank()) Text(feedback)
            }
        },
        confirmButton = {
            if (!done && !review && !info) Button(enabled = !busy, onClick = { send() }) {
                Text(if (request) "Submit request" else if (invite) "Send invitation" else "Send link")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(if (done || info || review) "Close" else "Cancel") } }
    )
}
