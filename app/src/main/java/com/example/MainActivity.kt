package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.components.AppSubscriptionInactiveScreen
import com.example.components.SafiriAIAssistantDialog
import com.example.models.SubscriptionStatus
import com.example.models.UserRole
import com.example.screens.AdminDashboard
import com.example.screens.DriverDashboard
import com.example.screens.LoginScreen
import com.example.screens.SchoolPortal
import com.example.screens.AccountActions
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.screens.ParentDashboard
import com.example.security.configureAppCheck
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BackgroundColor
import com.example.ui.theme.GreenAccent
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.AppViewModel
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    // Configure Firebase App Check with launch intent before any Compose UI or Firebase operations
    configureAppCheck(this, intent)
    
    // Ensure WebView code cache directories exist to avoid harmless Chromium simple_file_enumerator log warnings
    try {
      val webViewDir = java.io.File(cacheDir, "WebView/Default/HTTP Cache/Code Cache")
      java.io.File(webViewDir, "js").mkdirs()
      java.io.File(webViewDir, "wasm").mkdirs()
    } catch (ignored: Exception) {}

    enableEdgeToEdge()
    setContent {
      val viewModel: AppViewModel = viewModel()
      val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
      val isSystemDark = isSystemInDarkTheme()
      val darkTheme = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemDark
      }

      MyApplicationTheme(darkTheme = darkTheme) {
        val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
        val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { }
        LaunchedEffect(currentUser) {
          if (currentUser != null && android.os.Build.VERSION.SDK_INT >= 33 &&
            !com.example.notifications.SafiriNotificationManager.hasNotificationPermission(this@MainActivity)) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
          }
        }
        val currentRole by viewModel.currentRole.collectAsStateWithLifecycle()
        val enrollment = viewModel.enrollment
        val account by enrollment.state.collectAsStateWithLifecycle()
        LifecycleResumeEffect(account.uid) {
          if (account.uid != null && !account.verified && !account.busy) enrollment.refresh()
          onPauseOrDispose { }
        }
        val subscriptionStatus by viewModel.subscriptionStatus.collectAsStateWithLifecycle()
        val showAiDialog by viewModel.showAiAssistantDialog.collectAsStateWithLifecycle()
        val rateLimitNotice by viewModel.rateLimitNotice.collectAsStateWithLifecycle()
        val snackbarHostState = remember { SnackbarHostState() }

        LaunchedEffect(currentUser, currentRole) {
          if (currentUser != null && currentRole != null && !viewModel.supportsCloudPush) {
            snackbarHostState.showSnackbar(
              message = "Keep Safiri open and online for live alerts. Background push is unavailable on this phone.",
              actionLabel = "OK",
              duration = androidx.compose.material3.SnackbarDuration.Long
            )
          }
        }

        LaunchedEffect(rateLimitNotice) {
          val notice = rateLimitNotice
          if (!notice.isNullOrBlank()) {
            snackbarHostState.showSnackbar(notice)
            viewModel.clearRateLimitNotice()
          }
        }

        Scaffold(
          modifier = Modifier.fillMaxSize(),
          containerColor = BackgroundColor,
          snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { innerPadding ->
          val modifier = Modifier.padding(innerPadding)
          Box(modifier = Modifier.fillMaxSize()) {
            if (account.open) {
              SchoolPortal(account, enrollment, currentUser != null && currentRole != null,
                onSignOut = { viewModel.signOut() }, modifier = modifier)
            } else if (currentUser == null || currentRole == null) {
              LoginScreen(viewModel = viewModel, modifier = modifier)
            } else {
              Column(modifier.fillMaxSize()) {
                if (account.uid != null && account.email.equals(currentUser, ignoreCase = true)) {
                  AccountActions(account, enrollment)
                }
                if (subscriptionStatus == SubscriptionStatus.INACTIVE) {
                  when (currentRole) {
                    UserRole.DRIVER -> com.example.screens.DriverEmergency(viewModel, showButton = true)
                    UserRole.ADMIN -> com.example.screens.AdminSOSResolutionBanner(viewModel)
                    else -> Unit
                  }
                  Box(Modifier.weight(1f)) {
                    AppSubscriptionInactiveScreen(viewModel = viewModel, modifier = Modifier.fillMaxSize())
                  }
                } else {
                  val content = Modifier.weight(1f).fillMaxSize()
                  when (currentRole) {
                    UserRole.PARENT -> ParentDashboard(viewModel = viewModel, modifier = content)
                    UserRole.DRIVER -> DriverDashboard(viewModel = viewModel, modifier = content)
                    UserRole.ADMIN -> AdminDashboard(viewModel = viewModel, modifier = content)
                    else -> {}
                  }
                }
              }
            }

            if (!account.open && currentUser != null && currentRole != null) {
              MovableAiAssistantFab(
                onClick = { viewModel.openAiAssistantDialog() }
              )
            }

            if (!account.open && showAiDialog) {
              SafiriAIAssistantDialog(
                viewModel = viewModel,
                onDismiss = { viewModel.dismissAiAssistantDialog() }
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun MovableAiAssistantFab(
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val density = LocalDensity.current
  var offsetX by remember { mutableFloatStateOf(0f) }
  var offsetY by remember { mutableFloatStateOf(0f) }
  var isInitialized by remember { mutableStateOf(false) }
  var isDragging by remember { mutableStateOf(false) }
  var totalDragDistance by remember { mutableFloatStateOf(0f) }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val fabSize = 56.dp
    val fabSizePx = with(density) { fabSize.toPx() }
    val paddingPx = with(density) { 16.dp.toPx() }
    val bottomNavClearancePx = with(density) { 110.dp.toPx() } // Placed 110dp above bottom so it never covers the "Me" button

    if (!isInitialized && constraints.maxWidth > 0 && constraints.maxHeight > 0) {
      offsetX = (constraints.maxWidth.toFloat() - fabSizePx - paddingPx).coerceAtLeast(paddingPx)
      offsetY = (constraints.maxHeight.toFloat() - fabSizePx - bottomNavClearancePx).coerceAtLeast(paddingPx)
      isInitialized = true
    }

    FloatingActionButton(
      onClick = {
        if (totalDragDistance < 20f) {
          onClick()
        }
      },
      containerColor = GreenAccent,
      contentColor = Color.White,
      elevation = FloatingActionButtonDefaults.elevation(
        defaultElevation = if (isDragging) 12.dp else 6.dp,
        pressedElevation = 12.dp
      ),
      modifier = Modifier
        .offset {
          IntOffset(
            offsetX.roundToInt().coerceIn(0, (constraints.maxWidth - fabSizePx.toInt()).coerceAtLeast(0)),
            offsetY.roundToInt().coerceIn(0, (constraints.maxHeight - fabSizePx.toInt()).coerceAtLeast(0))
          )
        }
        .pointerInput(Unit) {
          detectDragGestures(
            onDragStart = {
              isDragging = true
              totalDragDistance = 0f
            },
            onDragEnd = {
              isDragging = false
            },
            onDragCancel = {
              isDragging = false
            },
            onDrag = { change, dragAmount ->
              change.consume()
              totalDragDistance += kotlin.math.abs(dragAmount.x) + kotlin.math.abs(dragAmount.y)
              offsetX = (offsetX + dragAmount.x).coerceIn(
                paddingPx,
                (constraints.maxWidth.toFloat() - fabSizePx - paddingPx).coerceAtLeast(paddingPx)
              )
              offsetY = (offsetY + dragAmount.y).coerceIn(
                paddingPx,
                (constraints.maxHeight.toFloat() - fabSizePx - paddingPx).coerceAtLeast(paddingPx)
              )
            }
          )
        }
        .testTag("global_gemini_ai_fab")
    ) {
      Icon(Icons.Filled.AutoAwesome, contentDescription = "Safiri AI Assistant")
    }
  }
}

