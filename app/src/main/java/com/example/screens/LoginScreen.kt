package com.example.screens

import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.util.Log
import androidx.compose.ui.platform.LocalContext
import com.example.security.GoogleAuthHelper
import kotlinx.coroutines.launch
import com.example.models.UserRole
import com.example.ui.theme.*
import com.example.viewmodel.AppViewModel

@Composable
fun LoginScreen(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val credentialManager = remember(context) { GoogleAuthHelper.credentialManagerIfAvailable(context) }

    var isSignUpMode by remember { mutableStateOf(false) }
    var showParentSignupWizard by remember { mutableStateOf(false) }
    var selectedRole by remember { mutableStateOf(UserRole.PARENT) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isGoogleSigningIn by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    if (showParentSignupWizard) {
        ParentSignupScreen(
            viewModel = viewModel,
            onBackToLogin = { showParentSignupWizard = false },
            modifier = modifier,
            initialEmail = email,
            initialPassword = password
        )
        return
    }

    LaunchedEffect(credentialManager) {
        if (credentialManager == null) return@LaunchedEffect
        GoogleAuthHelper.attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = { fbUser ->
                viewModel.handleGoogleFirebaseUser(
                    firebaseUser = fbUser,
                    selectedRole = selectedRole,
                    isSignUpMode = false,
                    automatic = true
                ) { success, msg ->
                    if (!success) errorMessage = msg
                }
            },
            onUnauthenticated = {},
            scope = coroutineScope
        )
    }

    LaunchedEffect(isSignUpMode) {
        if (isSignUpMode && selectedRole != UserRole.PARENT) {
            selectedRole = UserRole.PARENT
        }
    }

    LaunchedEffect(selectedRole, isSignUpMode) {
        errorMessage = null
        if (isSignUpMode) {
            email = ""
            password = ""
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BackgroundColor),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
        Spacer(modifier = Modifier.height(24.dp))

        // 1. Beautiful Hero Card containing Custom Generated Onboarding Art
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .clip(RoundedCornerShape(24.dp))
                .border(1.dp, BorderColor, RoundedCornerShape(24.dp))
        ) {
            Image(
                painter = painterResource(id = com.example.R.drawable.img_login_hero),
                contentDescription = "Safiri Onboarding Art",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            // Bottom shadow overlay gradient to integrate nicely with dark layout
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                BackgroundColor.copy(alpha = 0.85f)
                            )
                        )
                    )
            )
            
            // Neon glassmorphic Safiri badge floating centrally
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(20.dp))
                    .background(SurfaceColor.copy(alpha = 0.90f))
                    .border(1.dp, BorderColor, RoundedCornerShape(20.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Image(
                        painter = painterResource(id = com.example.R.drawable.img_app_logo),
                        contentDescription = "Safiri Logo",
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Safiri",
                            color = TextPrimaryColor,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-0.5).sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "School bus tracker • Nairobi",
            color = TextSecondaryColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(100.dp))
                .background(if (viewModel.isFirebaseAuthEnabled) GreenAccent.copy(alpha = 0.1f) else BorderColor.copy(alpha = 0.5f))
                .border(1.dp, if (viewModel.isFirebaseAuthEnabled) GreenAccent else BorderColor, RoundedCornerShape(100.dp))
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (viewModel.isFirebaseAuthEnabled) GreenAccent else TextTertiaryColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = when {
                    !viewModel.isFirebaseAuthEnabled -> "Account service unavailable"
                    credentialManager == null -> "Email sign-in"
                    else -> "Email or Google sign-in"
                },
                color = if (viewModel.isFirebaseAuthEnabled) GreenAccent else TextSecondaryColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // --- MODERN TABS FOR SIGN IN / SIGN UP ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SurfaceColor)
                .border(1.dp, BorderColor, RoundedCornerShape(12.dp))
                .padding(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (!isSignUpMode) AccentBlue else Color.Transparent)
                    .clickable { isSignUpMode = false }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Sign In",
                    color = if (!isSignUpMode) BackgroundColor else TextSecondaryColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSignUpMode) AccentBlue else Color.Transparent)
                    .clickable { isSignUpMode = true }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Sign Up",
                    color = if (isSignUpMode) BackgroundColor else TextSecondaryColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Error message banner
        if (errorMessage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RedAccent.copy(alpha = 0.15f))
                    .border(1.dp, RedAccent, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = "Error",
                    tint = RedAccent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = errorMessage ?: "",
                    color = RedAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        SchoolEntryButton { viewModel.enrollment.show() }
        Spacer(modifier = Modifier.height(18.dp))

        // Section label
        Text(
            text = "CHOOSE YOUR ROLE",
            color = TextTertiaryColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Start
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Role Selector Cards
        RoleCard(
            title = "Parent",
            description = "Track your child's bus live and get ETA updates.",
            icon = Icons.Filled.FamilyRestroom,
            selected = selectedRole == UserRole.PARENT,
            accentColor = AccentBlue,
            onClick = { selectedRole = UserRole.PARENT },
            testTag = "role_parent_card"
        )

        Spacer(modifier = Modifier.height(10.dp))

        RoleCard(
            title = "Driver",
            description = if (isSignUpMode) {
                "Activate your school invitation or sign in."
            } else {
                "Log routes, track boarding students & send SOS."
            },
            icon = Icons.Filled.DriveEta,
            selected = selectedRole == UserRole.DRIVER,
            accentColor = GreenAccent,
            enabled = true,
            onClick = { isSignUpMode = false; selectedRole = UserRole.DRIVER },
            testTag = "role_driver_card"
        )

        Spacer(modifier = Modifier.height(10.dp))

        RoleCard(
            title = "School Administrator",
            description = if (isSignUpMode) {
                "Register a new school with your email."
            } else {
                "Monitor the full fleet, manage rosters, send alerts."
            },
            icon = Icons.Filled.School,
            selected = selectedRole == UserRole.ADMIN,
            accentColor = PurpleAccent,
            enabled = true,
            onClick = {
                if (isSignUpMode) viewModel.enrollment.show()
                else selectedRole = UserRole.ADMIN
            },
            testTag = "role_admin_card"
        )

        Spacer(modifier = Modifier.height(24.dp))

        if (credentialManager != null) {
            OutlinedButton(
                onClick = {
                    if (isSignUpMode && selectedRole != UserRole.PARENT) {
                        errorMessage = "Only Parent accounts can self-register. Switch to Sign In for Driver or Administrator."
                        return@OutlinedButton
                    }
                    errorMessage = null
                    isGoogleSigningIn = true
                    GoogleAuthHelper.onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = { fbUser ->
                            viewModel.handleGoogleFirebaseUser(
                                firebaseUser = fbUser,
                                selectedRole = selectedRole,
                                isSignUpMode = isSignUpMode
                            ) { success, msg ->
                                isGoogleSigningIn = false
                                if (!success) errorMessage = msg
                            }
                        },
                        onAuthError = { err ->
                            isGoogleSigningIn = false
                            errorMessage = err
                        },
                        scope = coroutineScope,
                        onAuthCancelled = {
                            isGoogleSigningIn = false
                            Log.w("Auth", "Interactive Google Sign-In cancelled by user")
                        }
                    )
                },
                enabled = !isGoogleSigningIn,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = AccentBlue,
                    contentColor = BackgroundColor
                ),
                border = androidx.compose.foundation.BorderStroke(1.dp, AccentBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .testTag("google_auth_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "G",
                        color = BackgroundColor,
                        fontWeight = FontWeight.Black,
                        fontSize = 20.sp,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                    Text(
                        text = if (isSignUpMode) "Sign Up with Google" else "Sign In with Google",
                        color = BackgroundColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }

        if (isSignUpMode) {
            // The registration wizard also supports email-only accounts.
            OutlinedButton(
                onClick = { showParentSignupWizard = true },
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = SurfaceColor,
                    contentColor = TextPrimaryColor
                ),
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .testTag("submit_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "Start 3-Step Parent & Child Setup →",
                    color = TextPrimaryColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            var showEmailSignIn by remember(selectedRole, credentialManager) { mutableStateOf(credentialManager == null || selectedRole != UserRole.PARENT) }

            if (credentialManager != null) {
                TextButton(
                    onClick = { showEmailSignIn = !showEmailSignIn },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (showEmailSignIn) "Hide Email Sign-In" else "Sign in with email and password",
                        color = TextSecondaryColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (showEmailSignIn) {
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "EMAIL ADDRESS",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                Spacer(modifier = Modifier.height(6.dp))
                TextField(
                    value = email,
                    onValueChange = { email = it },
                    placeholder = { Text("email@safiri.co.ke", color = TextTertiaryColor) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = SurfaceColor,
                        unfocusedContainerColor = SurfaceColor,
                        disabledContainerColor = SurfaceColor,
                        focusedTextColor = TextPrimaryColor,
                        unfocusedTextColor = TextPrimaryColor,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(12.dp))
                        .testTag("email_input"),
                    singleLine = true
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "PASSWORD",
                    color = TextTertiaryColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                Spacer(modifier = Modifier.height(6.dp))
                TextField(
                    value = password,
                    onValueChange = { password = it },
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("••••••••", color = TextTertiaryColor) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = SurfaceColor,
                        unfocusedContainerColor = SurfaceColor,
                        disabledContainerColor = SurfaceColor,
                        focusedTextColor = TextPrimaryColor,
                        unfocusedTextColor = TextPrimaryColor,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, BorderColor, RoundedCornerShape(12.dp))
                        .testTag("password_input"),
                    singleLine = true
                )

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedButton(
                    onClick = {
                        if (email.trim().isEmpty() || password.trim().isEmpty()) {
                            errorMessage = "Please fill in all fields."
                        } else {
                            viewModel.signIn(email, password, selectedRole) { success, message ->
                                if (!success) errorMessage = message
                            }
                        }
                    },
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceColor,
                        contentColor = TextPrimaryColor
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("submit_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "Sign In with Email",
                        color = TextPrimaryColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            LoginHelp(selectedRole, email)
        }

        Spacer(modifier = Modifier.height(40.dp))
    }
    }

    // --- GOOGLE SIGNING IN LOADING OVERLAY ---
    if (isGoogleSigningIn) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            containerColor = SurfaceColor,
            shape = RoundedCornerShape(24.dp),
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        color = AccentBlue,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Connecting to Google...",
                        color = TextPrimaryColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Securing credential handshakes",
                        color = TextSecondaryColor,
                        fontSize = 11.sp
                    )
                }
            }
        )
    }
}

@Composable
fun RoleCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
    badgeText: String? = null
) {
    val cardBg = when {
        !enabled -> SurfaceColor.copy(alpha = 0.55f)
        selected -> Surface2Color
        else -> SurfaceColor
    }
    val cardBorderColor = if (selected && enabled) accentColor else BorderColor

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .border(1.dp, cardBorderColor, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(16.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected && enabled) accentColor.copy(alpha = 0.2f) else Surface2Color),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = "$title Icon",
                tint = if (selected && enabled) accentColor else TextSecondaryColor.copy(alpha = if (enabled) 1f else 0.6f),
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = when {
                        !enabled -> TextSecondaryColor
                        selected -> accentColor
                        else -> TextPrimaryColor
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                if (!badgeText.isNullOrBlank()) {
                    Text(
                        text = badgeText,
                        color = TextTertiaryColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Selected",
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = description,
                color = TextSecondaryColor.copy(alpha = if (enabled) 1f else 0.75f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}
