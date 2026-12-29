package com.example.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.security.GoogleAuthHelper
import com.example.ui.theme.*
import com.example.viewmodel.AppViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentSignupScreen(
    viewModel: AppViewModel,
    onBackToLogin: () -> Unit,
    modifier: Modifier = Modifier,
    initialFullName: String = "",
    initialEmail: String = "",
    initialPassword: String = ""
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val credentialManager = remember(context) { GoogleAuthHelper.credentialManagerIfAvailable(context) }

    var step by remember { mutableIntStateOf(1) }

    BackHandler {
        if (step > 1) {
            step--
        } else {
            onBackToLogin()
        }
    }

    // Keep passwords in memory for this form only.
    var password by remember { mutableStateOf(initialPassword) }
    var confirmPassword by remember { mutableStateOf("") }
    val initialGoogleEmail = remember(credentialManager) {
        if (credentialManager != null) viewModel.googleSignedInEmail.orEmpty() else ""
    }
    val initialGoogleName = remember { viewModel.googleSignedInName.orEmpty() }
    var fullName by remember {
        mutableStateOf(initialFullName.ifBlank { initialGoogleName })
    }
    var email by remember {
        mutableStateOf(initialEmail.ifBlank { initialGoogleEmail })
    }
    var verifiedGoogleEmail by remember { mutableStateOf(initialGoogleEmail) }
    var isVerifyingGoogle by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("+254 ") }
    var selectedPhotoUri by remember { mutableStateOf<Uri?>(null) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedPhotoUri = uri
        }
    }

    var childName by remember { mutableStateOf("") }
    var childGrade by remember {
        mutableStateOf(if (com.example.BuildConfig.DEBUG) "Grade 3" else "")
    }
    var schoolName by remember {
        mutableStateOf(if (com.example.BuildConfig.DEBUG) "St. Austin's Academy" else "")
    }
    var pickupStop by remember {
        mutableStateOf(if (com.example.BuildConfig.DEBUG) "Kawangware Stop" else "")
    }
    var selectedAvatarIndex by remember { mutableIntStateOf(0) }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    val formScroll = rememberScrollState()
    LaunchedEffect(step, errorMessage) { formScroll.scrollTo(0) }

    // Dropdown expanded states
    var gradeDropdownExpanded by remember { mutableStateOf(false) }
    var schoolDropdownExpanded by remember { mutableStateOf(false) }
    var stopDropdownExpanded by remember { mutableStateOf(false) }

    val gradeOptions = listOf(
        "PP1", "PP2", "Grade 1", "Grade 2", "Grade 3", "Grade 4", "Grade 5",
        "Grade 6", "Grade 7", "Grade 8", "Grade 9", "Form 1", "Form 2", "Form 3", "Form 4"
    )

    val schoolOptions = listOf(
        "St. Austin's Academy",
        "St. Mary's Academy",
        "Mbagathi Road Primary",
        "Kilimani Heights School",
        "Lavington Primary School"
    )

    val stopOptions = listOf(
        "Kawangware Stop",
        "Kilimani Stop",
        "Westlands Hub",
        "Lavington Green",
        "Upper Hill Stop",
        "Ngong Road Junction"
    )

    val avatarColors = listOf(
        AccentBlue, GreenAccent, AmberAccent, PurpleAccent, RedAccent
    )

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
                .verticalScroll(formScroll)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Navigation Bar (Back button and Progress Indicator)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = {
                        if (step > 1) {
                            step--
                            errorMessage = null
                        } else {
                            onBackToLogin()
                        }
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SurfaceColor)
                        .border(1.dp, BorderColor, CircleShape)
                        .testTag("signup_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimaryColor
                    )
                }

                // Step Progress Indicator
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (i in 1..3) {
                        val isCurrent = step == i
                        val isDone = step > i

                        Box(
                            modifier = Modifier
                                .size(if (isCurrent) 32.dp else 24.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isCurrent -> AccentBlue
                                        isDone -> GreenAccent
                                        else -> Surface3Color
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isDone) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = "Done",
                                    tint = BackgroundColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            } else {
                                Text(
                                    text = "$i",
                                    color = if (isCurrent) BackgroundColor else TextSecondaryColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (i < 3) {
                            Box(
                                modifier = Modifier
                                    .width(20.dp)
                                    .height(2.dp)
                                    .background(if (step > i) GreenAccent else Surface3Color)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(40.dp)) // balance layout
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Error banner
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
                Spacer(modifier = Modifier.height(16.dp))
            }

            // --- STEP CONTENT ---
            when (step) {
                // Step 1. Use an email account, or Google when supported.
                1 -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Create Parent Account",
                            color = TextPrimaryColor,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Step 1 of 3 · Sign-in and contact details",
                            color = TextSecondaryColor,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 20.dp)
                        )

                        if (credentialManager != null) {
                            // Google Account Verification Card
                            Text(
                                text = "GOOGLE ACCOUNT (OPTIONAL)",
                                color = TextTertiaryColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.5.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            if (verifiedGoogleEmail.isNotBlank()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GreenAccent.copy(alpha = 0.12f))
                                        .border(1.dp, GreenAccent, RoundedCornerShape(12.dp))
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.VerifiedUser,
                                        contentDescription = "Google Verified",
                                        tint = GreenAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Google Account Linked",
                                            color = GreenAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = verifiedGoogleEmail,
                                            color = TextPrimaryColor,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        errorMessage = null
                                        isVerifyingGoogle = true
                                        GoogleAuthHelper.onGoogleSignInClicked(
                                            context = context,
                                            credentialManager = credentialManager,
                                            onAuthSuccess = { fbUser ->
                                                isVerifyingGoogle = false
                                                val resolvedEmail = fbUser.email?.trim()?.lowercase().orEmpty()
                                                verifiedGoogleEmail = resolvedEmail
                                                if (resolvedEmail.isNotBlank()) {
                                                    email = resolvedEmail
                                                    password = ""
                                                    confirmPassword = ""
                                                }
                                                if (fullName.isBlank() && !fbUser.displayName.isNullOrBlank()) {
                                                    fullName = fbUser.displayName.orEmpty()
                                                }
                                            },
                                            onAuthError = { err ->
                                                isVerifyingGoogle = false
                                                errorMessage = err
                                            },
                                            scope = coroutineScope,
                                            onAuthCancelled = {
                                                isVerifyingGoogle = false
                                            }
                                        )
                                    },
                                    enabled = !isVerifyingGoogle,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = SurfaceColor,
                                        contentColor = TextPrimaryColor
                                    ),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, AccentBlue),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("parent_signup_google_button")
                                ) {
                                    if (isVerifyingGoogle) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text("Connecting to Google...", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    } else {
                                        Text("G", color = AccentBlue, fontWeight = FontWeight.Black, fontSize = 18.sp)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text("Verify Google Account", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        if (verifiedGoogleEmail.isBlank()) {
                            if (credentialManager != null) {
                                Text("Or create an account with email", color = TextSecondaryColor)
                                Spacer(Modifier.height(8.dp))
                            }
                            OutlinedTextField(
                                value = email, onValueChange = { email = it.trim().take(160) },
                                label = { Text("Email address") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                singleLine = true, enabled = !isVerifyingGoogle,
                                modifier = Modifier.fillMaxWidth().testTag("parent_email_input")
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = password, onValueChange = { password = it },
                                label = { Text("Password") },
                                supportingText = { Text("Use at least 8 characters.") },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true, enabled = !isVerifyingGoogle,
                                modifier = Modifier.fillMaxWidth().testTag("parent_password_input")
                            )
                            OutlinedTextField(
                                value = confirmPassword, onValueChange = { confirmPassword = it },
                                label = { Text("Confirm password") },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true, enabled = !isVerifyingGoogle,
                                modifier = Modifier.fillMaxWidth().testTag("parent_confirm_input")
                            )
                            Spacer(Modifier.height(16.dp))
                        }

                        // Full Name
                        Text(
                            text = "FULL NAME",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = fullName,
                            onValueChange = { fullName = it },
                            placeholder = { Text("e.g. Sarah Ochieng", color = TextTertiaryColor) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = BorderColor,
                                focusedContainerColor = SurfaceColor,
                                unfocusedContainerColor = SurfaceColor,
                                focusedTextColor = TextPrimaryColor,
                                unfocusedTextColor = TextPrimaryColor
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("parent_fullname_input")
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Phone Number
                        Text(
                            text = "PHONE NUMBER (KENYAN FORMAT +254)",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = phone,
                            onValueChange = { phone = it },
                            placeholder = { Text("+254 712 345 678", color = TextTertiaryColor) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = BorderColor,
                                focusedContainerColor = SurfaceColor,
                                unfocusedContainerColor = SurfaceColor,
                                focusedTextColor = TextPrimaryColor,
                                unfocusedTextColor = TextPrimaryColor
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("parent_phone_input")
                        )

                        Spacer(modifier = Modifier.height(32.dp))

                        Button(
                            onClick = {
                                if (fullName.trim().length < 2) {
                                    errorMessage = "Please enter your full name."
                                } else if (phone.trim().length < 9) {
                                    errorMessage = "Please enter a valid Kenyan phone number."
                                } else if (verifiedGoogleEmail.isBlank() &&
                                    !android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()) {
                                    errorMessage = "Enter a valid email address."
                                } else if (verifiedGoogleEmail.isBlank() && (password.isBlank() || password.length < 8)) {
                                    errorMessage = "Choose a password with at least 8 characters."
                                } else if (verifiedGoogleEmail.isBlank() && password != confirmPassword) {
                                    errorMessage = "The passwords do not match."
                                } else {
                                    errorMessage = null
                                    step = 2
                                }
                            },
                            enabled = !isVerifyingGoogle,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("step1_continue_button")
                        ) {
                            Text(
                                text = "Continue to Child Details →",
                                color = BackgroundColor,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // ==================== STEP 2: CHILD DETAILS ====================
                2 -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Tell Us About Your Child",
                            color = TextPrimaryColor,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Step 2 of 3 — Student details, grade & bus stop",
                            color = TextSecondaryColor,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 24.dp)
                        )

                        // Child's Full Name
                        Text(
                            text = "CHILD'S FULL NAME",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = childName,
                            onValueChange = { childName = it },
                            placeholder = { Text("e.g. Liam Ochieng", color = TextTertiaryColor) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = BorderColor,
                                focusedContainerColor = SurfaceColor,
                                unfocusedContainerColor = SurfaceColor,
                                focusedTextColor = TextPrimaryColor,
                                unfocusedTextColor = TextPrimaryColor
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("child_fullname_input")
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Class / Grade Dropdown
                        Text(
                            text = "CLASS / GRADE",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        ExposedDropdownMenuBox(
                            expanded = gradeDropdownExpanded,
                            onExpandedChange = { gradeDropdownExpanded = !gradeDropdownExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = childGrade,
                                onValueChange = {},
                                readOnly = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = gradeDropdownExpanded) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentBlue,
                                    unfocusedBorderColor = BorderColor,
                                    focusedContainerColor = SurfaceColor,
                                    unfocusedContainerColor = SurfaceColor,
                                    focusedTextColor = TextPrimaryColor,
                                    unfocusedTextColor = TextPrimaryColor
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth()
                                    .testTag("child_grade_dropdown")
                            )
                            ExposedDropdownMenu(
                                expanded = gradeDropdownExpanded,
                                onDismissRequest = { gradeDropdownExpanded = false },
                                modifier = Modifier.background(SurfaceColor)
                            ) {
                                gradeOptions.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option, color = TextPrimaryColor) },
                                        onClick = {
                                            childGrade = option
                                            gradeDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        ParentSchoolLookup { schoolName = it }
                        // School Name Dropdown / Input
                        Text(
                            text = "SCHOOL NAME",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        ExposedDropdownMenuBox(
                            expanded = schoolDropdownExpanded,
                            onExpandedChange = { schoolDropdownExpanded = !schoolDropdownExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = schoolName,
                                onValueChange = { schoolName = it },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = schoolDropdownExpanded) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentBlue,
                                    unfocusedBorderColor = BorderColor,
                                    focusedContainerColor = SurfaceColor,
                                    unfocusedContainerColor = SurfaceColor,
                                    focusedTextColor = TextPrimaryColor,
                                    unfocusedTextColor = TextPrimaryColor
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth()
                                    .testTag("school_name_dropdown")
                            )
                            ExposedDropdownMenu(
                                expanded = schoolDropdownExpanded,
                                onDismissRequest = { schoolDropdownExpanded = false },
                                modifier = Modifier.background(SurfaceColor)
                            ) {
                                schoolOptions.forEach { school ->
                                    DropdownMenuItem(
                                        text = { Text(school, color = TextPrimaryColor) },
                                        onClick = {
                                            schoolName = school
                                            schoolDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Pickup Stop Dropdown
                        Text(
                            text = "PICKUP STOP",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        ExposedDropdownMenuBox(
                            expanded = stopDropdownExpanded,
                            onExpandedChange = { stopDropdownExpanded = !stopDropdownExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = pickupStop,
                                onValueChange = {},
                                readOnly = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = stopDropdownExpanded) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentBlue,
                                    unfocusedBorderColor = BorderColor,
                                    focusedContainerColor = SurfaceColor,
                                    unfocusedContainerColor = SurfaceColor,
                                    focusedTextColor = TextPrimaryColor,
                                    unfocusedTextColor = TextPrimaryColor
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth()
                                    .testTag("pickup_stop_dropdown")
                            )
                            ExposedDropdownMenu(
                                expanded = stopDropdownExpanded,
                                onDismissRequest = { stopDropdownExpanded = false },
                                modifier = Modifier.background(SurfaceColor)
                            ) {
                                stopOptions.forEach { stop ->
                                    DropdownMenuItem(
                                        text = { Text(stop, color = TextPrimaryColor) },
                                        onClick = {
                                            pickupStop = stop
                                            stopDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        // Child Avatar/Profile Color Selection
                        Text(
                            text = "PROFILE AVATAR COLOR (OPTIONAL)",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            avatarColors.forEachIndexed { idx, color ->
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(color.copy(alpha = 0.2f))
                                        .border(
                                            width = if (selectedAvatarIndex == idx) 3.dp else 1.dp,
                                            color = if (selectedAvatarIndex == idx) color else BorderColor,
                                            shape = CircleShape
                                        )
                                        .clickable { selectedAvatarIndex = idx },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Face,
                                        contentDescription = "Avatar",
                                        tint = color,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = "STUDENT PHOTO (OPTIONAL)",
                            color = TextTertiaryColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SurfaceColor)
                                .border(1.dp, BorderColor, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(avatarColors[selectedAvatarIndex].copy(alpha = 0.2f))
                                    .border(1.5.dp, avatarColors[selectedAvatarIndex], CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selectedPhotoUri != null) {
                                    AsyncImage(
                                        model = selectedPhotoUri,
                                        contentDescription = "Selected Student Photo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.AddAPhoto,
                                        contentDescription = "No Student Photo Selected",
                                        tint = avatarColors[selectedAvatarIndex],
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (selectedPhotoUri != null) "Photo ready for upload" else "Add student ID photo",
                                    color = TextPrimaryColor,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (viewModel.isSupabaseStorageConfigured) {
                                        "Backed up securely to Supabase Storage"
                                    } else {
                                        "Backed up securely to Firebase Cloud"
                                    },
                                    color = TextSecondaryColor,
                                    fontSize = 11.sp
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("signup_pick_photo_button")
                            ) {
                                Text(
                                    text = if (selectedPhotoUri != null) "Change" else "Choose",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (selectedPhotoUri != null) {
                                IconButton(
                                    onClick = { selectedPhotoUri = null },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Clear selected photo",
                                        tint = TextSecondaryColor
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(32.dp))

                        Button(
                            onClick = {
                                if (childName.trim().isEmpty()) {
                                    errorMessage = "Please enter your child's full name."
                                } else if (schoolName.trim().isEmpty()) {
                                    errorMessage = "Please enter or select a school."
                                } else if (pickupStop.isBlank()) {
                                    errorMessage = "Select a pickup stop."
                                } else {
                                    errorMessage = null
                                    step = 3
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("step2_continue_button")
                        ) {
                            Text(
                                text = "Continue to Confirmation →",
                                color = BackgroundColor,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // ==================== STEP 3: CONFIRMATION ====================
                3 -> {
                    val parentFirstName = fullName.trim().split(" ").firstOrNull() ?: fullName
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "All Set, $parentFirstName!",
                            color = TextPrimaryColor,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Step 3 of 3 — Review your details before submitting",
                            color = TextSecondaryColor,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 20.dp)
                        )

                        // Confirmation Summary Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceColor),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                                .padding(vertical = 4.dp)
                        ) {
                            Column(modifier = Modifier.padding(20.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(CircleShape)
                                            .background(avatarColors[selectedAvatarIndex].copy(alpha = 0.2f))
                                            .border(2.dp, avatarColors[selectedAvatarIndex], CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (selectedPhotoUri != null) {
                                            AsyncImage(
                                                model = selectedPhotoUri,
                                                contentDescription = "Child Photo Preview",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.Face,
                                                contentDescription = "Child Avatar",
                                                tint = avatarColors[selectedAvatarIndex],
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column {
                                        Text(
                                            text = childName,
                                            color = TextPrimaryColor,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "$childGrade • $schoolName",
                                            color = AccentBlue,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                Divider(
                                    modifier = Modifier.padding(vertical = 16.dp),
                                    color = BorderColor
                                )

                                SummaryDetailRow(label = "Parent", value = "$fullName ($phone)")
                                SummaryDetailRow(label = "Email", value = email)
                                SummaryDetailRow(label = "Assigned Stop", value = pickupStop)
                                SummaryDetailRow(
                                    label = "Assigned Bus",
                                    value = if (com.example.BuildConfig.DEBUG) "Demo assignment (debug only)" else "Pending school assignment"
                                )
                                SummaryDetailRow(label = "Data Sync", value = "Live tracking starts after school and route assignment")
                            }
                        }

                        Spacer(modifier = Modifier.height(32.dp))

                        Button(
                            onClick = {
                                isLoading = true
                                errorMessage = null
                                viewModel.registerParentWithChild(
                                    parentFullName = fullName,
                                    parentEmail = email.ifBlank { verifiedGoogleEmail },
                                    parentPassword = if (verifiedGoogleEmail.isBlank()) password else "",
                                    parentPhone = phone,
                                    childFullName = childName,
                                    childGrade = childGrade,
                                    schoolName = schoolName,
                                    pickupStop = pickupStop,
                                    photoUri = selectedPhotoUri
                                ) { success, msg ->
                                    isLoading = false
                                    if (!success) {
                                        errorMessage = msg
                                    }
                                }
                            },
                            enabled = !isLoading,
                            colors = ButtonDefaults.buttonColors(containerColor = GreenAccent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("start_tracking_button")
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    color = BackgroundColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.DirectionsBus,
                                        contentDescription = "Start",
                                        tint = BackgroundColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (verifiedGoogleEmail.isBlank()) "Create account & send link" else "Create account",
                                        color = BackgroundColor,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SummaryDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = TextTertiaryColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(text = value, color = TextPrimaryColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
