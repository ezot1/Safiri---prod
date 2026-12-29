package com.example

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.components.mapUri
import com.example.location.DriverLocationTracker
import com.example.models.FleetBusItem
import com.example.models.StudentStatus
import com.example.notifications.LocalAttendanceAlerts
import com.example.screens.LoginScreen
import com.example.screens.ParentSignupScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.AppViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NoPlayServicesTest {
    @get:Rule val ui = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test fun noGooglePromptAndEmailIsVisibleForEveryPortal() {
        assertFalse(app.hasPlayServices())
        val vm = AppViewModel(app)
        assertFalse(vm.supportsCloudPush)
        ui.setContent { MyApplicationTheme { LoginScreen(viewModel = vm) } }
        for (portal in listOf("role_parent_card", "role_driver_card", "role_admin_card")) {
            ui.onNodeWithTag(portal).performScrollTo().performClick()
            ui.onNodeWithTag("google_auth_button").assertDoesNotExist()
            ui.onNodeWithTag("email_input").performScrollTo().assertIsDisplayed()
            ui.onNodeWithTag("password_input").assertExists()
            ui.onNodeWithTag("forgot_password").assertExists()
        }
    }

    @Test fun firstTimeOptionsDoNotReplaceTheCommonSignInForm() {
        val vm = AppViewModel(app)
        ui.setContent { MyApplicationTheme { LoginScreen(viewModel = vm) } }
        ui.onNodeWithTag("email_input").performTextInput("staff@example.org")
        ui.onNodeWithTag("password_input").performTextInput("test-password")
        ui.onNodeWithContentDescription("Show password").performClick()
        ui.onNodeWithContentDescription("Hide password").performClick()
        for ((tag, action) in listOf("role_driver_card" to "activate_account",
            "role_admin_card" to "open_school", "role_parent_card" to "new_parent")) {
            ui.onNodeWithTag(tag).performScrollTo().performClick()
            ui.onNodeWithTag(action).assertExists()
            ui.onNodeWithTag("email_input").assertTextContains("staff@example.org")
            ui.onNodeWithTag("submit_button").assertIsEnabled()
        }
    }

    @Test fun blankCredentialsShowInlineGuidance() {
        val vm = AppViewModel(app)
        ui.setContent { MyApplicationTheme { LoginScreen(viewModel = vm) } }
        ui.onNodeWithTag("submit_button").performScrollTo().performClick()
        ui.onNodeWithText("Enter a valid email address.").assertExists()
        ui.onNodeWithTag("email_input").performTextInput("driver@example.org")
        ui.onNodeWithTag("submit_button").performScrollTo().performClick()
        ui.onNodeWithText("Enter your password.").assertExists()
    }

    @Test fun parentContinuesWithMatchingPasswordsWithoutAnExternalAccount() {
        assertFalse(app.hasPlayServices())
        val vm = AppViewModel(app)
        ui.setContent { MyApplicationTheme { ParentSignupScreen(vm, onBackToLogin = {}) } }
        ui.onNodeWithTag("parent_signup_google_button").assertDoesNotExist()
        fun enter(tag: String, value: String) {
            ui.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)
        }
        enter("parent_email_input", "guardian@example.test")
        enter("parent_password_input", "test-password")
        enter("parent_confirm_input", "different-password")
        enter("parent_fullname_input", "Test Guardian")
        enter("parent_phone_input", "+254700000000")
        ui.onNodeWithTag("step1_continue_button").performScrollTo().performClick()
        ui.onNodeWithText("The passwords do not match.").assertExists()
        enter("parent_confirm_input", "test-password")
        ui.onNodeWithTag("step1_continue_button").performScrollTo().performClick()
        ui.onNodeWithTag("school_name_dropdown").assertExists()
    }

    @Test fun androidGpsDeliversAnAccurateLocationWithoutPlayServices() = runBlocking {
        assertFalse(app.hasPlayServices())
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val service = app.getSystemService(LocationManager::class.java)!!
        shadowOf(service).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val next = async { withTimeout(5000) { DriverLocationTracker.locationUpdates(app).first() } }
        yield()
        yield()
        val fix = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -1.2825
            longitude = 36.745
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            accuracy = 8f
        }
        shadowOf(service).simulateLocation(fix)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(fix.latitude, next.await().latitude, 0.000001)
    }

    @Test fun noUpdatesWithoutDriverPermission() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val failure = runCatching { withTimeout(3000) { DriverLocationTracker.locationUpdates(app).first() } }.exceptionOrNull()
        assertTrue(failure is SecurityException)
    }
}

class DeviceFallbackTest {
    @Test fun mapOpensOnlyForFreshCoordinatesWithNoStudentOrPlate() {
        val bus = FleetBusItem("bus", "BUS 01", "Test driver", 0, 0, 15, "Active", Color.Blue,
            latitude = -1.2825, longitude = 36.745, fixMillis = 100_000L)
        assertEquals("geo:-1.282500,36.745000?q=-1.282500,36.745000", bus.mapUri(105_000L))
        assertNull(bus.mapUri(190_001L))
        assertNull(bus.copy(latitude = 93.0).mapUri(100_000L))
        assertNull(bus.copy(fixMillis = null).mapUri(100_000L))
    }

    @Test fun localUpdatesIgnoreInitialSnapshotsDuplicatesAndRemovedAssignments() {
        val alerts = LocalAttendanceAlerts()
        fun update(status: StudentStatus) = alerts.update(mapOf("child" to status), true, true)
        assertTrue(update(StudentStatus.NOT_BOARDED).isEmpty())
        assertEquals(setOf("child"), update(StudentStatus.BOARDED))
        assertTrue(update(StudentStatus.BOARDED).isEmpty())
        assertEquals(setOf("child"), update(StudentStatus.DROPPED_OFF))
        alerts.update(emptyMap(), true, true)
        assertTrue(update(StudentStatus.BOARDED).isEmpty())
        assertTrue(alerts.update(mapOf("child" to StudentStatus.DROPPED_OFF), true, false).isEmpty())
    }
}
