package com.example.screens

import android.util.Patterns
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.models.UserRole
import com.example.security.GoogleAuthHelper
import com.example.ui.theme.*
import com.example.viewmodel.AppViewModel

@Composable
fun LoginScreen(viewModel: AppViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { GoogleAuthHelper.credentialManagerIfAvailable(context) }
    val pending by viewModel.signingIn.collectAsStateWithLifecycle()
    val sessionError by viewModel.signInMessage.collectAsStateWithLifecycle()
    var google by remember { mutableStateOf(false) }
    var parentSetup by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var setup by rememberSaveable { mutableStateOf(UserRole.PARENT) }
    val busy = pending || google
    val setupNeeded by viewModel.googleSetup.collectAsStateWithLifecycle()
    if (setupNeeded) {
        AlertDialog(onDismissRequest = { viewModel.signOut() },
            title = { Text("Finish account setup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("This Google account has no assigned role. Drivers should use the email their school invited.")
                    Button(onClick = {
                        email = viewModel.googleSignedInEmail.orEmpty()
                        viewModel.chooseGoogleSetup(false)
                        parentSetup = true
                    }) { Text("Set up parent and child") }
                    SchoolEntryButton { viewModel.chooseGoogleSetup(true) }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::signOut) { Text("Use a different account") } })
        return
    }

    var phonePortal by rememberSaveable { mutableStateOf(false) }
    val restoredPhone by viewModel.restoredPhone.collectAsStateWithLifecycle()
    if (phonePortal || restoredPhone) {
        PhonePortal(modifier) { phonePortal = false }
        return
    }

    if (parentSetup) {
        ParentSignupScreen(viewModel, onBackToLogin = {
            if (viewModel.googleSignedInEmail != null) viewModel.signOut()
            parentSetup = false
        }, modifier = modifier, initialEmail = email.trim())
        return
    }

    fun resetError() {
        error = null
        viewModel.dismissSignInMessage()
    }

    fun submit() {
        if (busy) return
        focus.clearFocus()
        resetError()
        when {
            !Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches() -> error = "Enter a valid email address."
            password.isEmpty() -> error = "Enter your password."
            else -> viewModel.signIn(email.trim(), password) { success, message ->
                if (!success) error = message
            }
        }
    }

    Surface(modifier.fillMaxSize(), color = BackgroundColor, contentColor = TextPrimaryColor) {
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.img_app_logo), contentDescription = null,
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)))
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("Safiri", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("School bus tracker", color = TextSecondaryColor)
                    }
                }
                Text("Sign in", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (viewModel.isFirebaseAuthEnabled) {
                    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        onClick = { phonePortal = true }) { Text("School phone sign-in") }
                }
                Text("Parents, drivers and attendants can check their school assignments by phone. Use email for existing dashboards.",
                    color = TextSecondaryColor, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(email, { email = it.take(254); resetError() },
                    enabled = !busy, label = { Text("Email address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag("email_input"))
                OutlinedTextField(password, { password = it; resetError() },
                    enabled = !busy, label = { Text("Password") }, singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (visible) "Hide password" else "Show password")
                        }
                    }, modifier = Modifier.fillMaxWidth().testTag("password_input"))
                (error ?: sessionError)?.let {
                    Text(it, color = RedAccent, modifier = Modifier.testTag("sign_in_error"))
                }
                Button(onClick = { submit() }, enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = BackgroundColor),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("submit_button")) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(if (busy) "  Signing in…" else "Sign in", fontWeight = FontWeight.Bold)
                }
                if (manager != null) {
                    OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("google_auth_button"),
                        onClick = {
                            focus.clearFocus()
                            resetError()
                            google = true
                            GoogleAuthHelper.onGoogleSignInClicked(context, manager, { user ->
                                viewModel.handleGoogleFirebaseUser(user) { success, message ->
                                    google = false
                                    if (!success) error = message
                                }
                            }, { message -> google = false; error = message }, scope, { google = false })
                        }) { Text("Continue with Google", color = AccentBlue) }
                }
                LoginHelp(UserRole.PARENT, email)
                HorizontalDivider(color = BorderColor)
                Text("First time here?", fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((role, label) in listOf(UserRole.PARENT to "Parent", UserRole.DRIVER to "Driver",
                        UserRole.ADMIN to "Admin")) {
                        FilterChip(selected = setup == role, enabled = !busy, onClick = {
                            focus.clearFocus()
                            setup = role
                        }, label = { Text(label) }, modifier = Modifier.weight(1f)
                            .testTag("role_" + role.name.lowercase() + "_card"))
                    }
                }
                if (!busy) when (setup) {
                    UserRole.PARENT -> OutlinedButton(onClick = {
                        password = ""
                        parentSetup = true
                    }, modifier = Modifier.fillMaxWidth().testTag("new_parent")) {
                        Text("Set up parent and child", color = AccentBlue)
                    }
                    UserRole.DRIVER -> StaffActivation(UserRole.DRIVER, email)
                    UserRole.ADMIN -> {
                        SchoolEntryButton { viewModel.enrollment.show() }
                        StaffActivation(UserRole.ADMIN, email)
                    }
                }
            }
        }
    }
}
