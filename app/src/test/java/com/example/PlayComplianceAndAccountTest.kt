package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.database.AppDatabase
import com.example.database.SafiriPreferencesStore
import com.example.database.UserEntity
import com.example.models.NotificationDeliveryChannel
import com.example.models.UserRole
import com.example.screens.AdminFleetTab
import com.example.screens.DriverRouteTab
import com.example.screens.ParentMeTab
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.AppViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlayComplianceAndAccountTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun manifest_disablesCleartextTraffic_andOmitsProhibitedPlayPermissions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)

        assertEquals(
            "usesCleartextTraffic must be false",
            0,
            appInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC
        )

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()

        assertFalse(requested.contains("android.permission.READ_EXTERNAL_STORAGE"))
        assertFalse(requested.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
        assertFalse(requested.contains("android.permission.READ_MEDIA_IMAGES"))
        assertFalse(requested.contains("android.permission.READ_MEDIA_VIDEO"))
        assertFalse(requested.contains(Manifest.permission.SEND_SMS))
        assertFalse(requested.contains(Manifest.permission.READ_SMS))
        assertFalse(requested.contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        assertFalse(requested.contains("android.permission.QUERY_ALL_PACKAGES"))
        assertTrue(requested.contains(Manifest.permission.ACCESS_FINE_LOCATION))
    }

    @Test
    fun preferencesStore_andUserDao_clearOnAccountDeletionCleanup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SafiriPreferencesStore(context)
        store.saveThemeMode(AppThemeMode.LIGHT)
        store.saveSchoolProfile("Safiri Academy", "Nairobi", "ops@safiri.example")

        val saved = store.preferencesFlow.first()
        assertEquals(AppThemeMode.LIGHT, saved.themeMode)
        assertEquals("Safiri Academy", saved.schoolProfile.schoolName)

        store.clearAll()
        val cleared = store.preferencesFlow.first()
        assertEquals(AppThemeMode.DARK, cleared.themeMode)
        assertEquals("", cleared.schoolProfile.schoolName)

        val dao = AppDatabase.getDatabase(context).userDao()
        val email = "delete_test@safiri.example"
        dao.insertUser(
            UserEntity(
                email = email,
                name = "Delete Me",
                role = "PARENT",
                provider = "email",
                passwordHash = AppViewModel.hashPasswordSalted("StrongPass#2026")
            )
        )
        assertEquals("Delete Me", dao.getUserByEmail(email)?.name)

        dao.deleteUserByEmail(email)
        assertNull(dao.getUserByEmail(email))
    }

    @Test
    fun deleteCurrentAccount_clearsLocalSessionUserAndPreferences() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>() as Application
        val dao = AppDatabase.getDatabase(app).userDao()
        val testEmail = "account_wipe@safiri.example"
        dao.insertUser(
            UserEntity(
                email = testEmail,
                name = "Account Wipe User",
                role = "PARENT",
                provider = "email",
                passwordHash = AppViewModel.hashPasswordSalted("StrongPass#2026")
            )
        )

        val store = SafiriPreferencesStore(app)
        store.saveThemeMode(AppThemeMode.LIGHT)

        // Robolectric has no live credential provider to complete the sign-out request.
        var credentialsCleared = false
        val viewModel = AppViewModel(app, clearCredentials = { credentialsCleared = true })
        ShadowLooper.idleMainLooper()

        if (BuildConfig.DEBUG) {
            val signInLatch = CountDownLatch(1)
            viewModel.signIn(testEmail, "StrongPass#2026", UserRole.PARENT) { _, _ ->
                signInLatch.countDown()
            }
            var signInWait = 0
            while (!signInLatch.await(25, TimeUnit.MILLISECONDS) && signInWait < 120) {
                ShadowLooper.idleMainLooper()
                signInWait++
            }
            assertEquals(testEmail, viewModel.currentUser.value)
        }

        val deleteLatch = CountDownLatch(1)
        var deletedOk = false
        viewModel.deleteCurrentAccount { ok, _ ->
            deletedOk = ok
            deleteLatch.countDown()
        }

        var attempts = 0
        while (!deleteLatch.await(25, TimeUnit.MILLISECONDS) && attempts < 120) {
            ShadowLooper.idleMainLooper()
            attempts++
        }

        assertTrue("Expected deleteCurrentAccount callback", deleteLatch.count == 0L)
        assertTrue(deletedOk)
        assertTrue("Expected credential cleanup", credentialsCleared)
        assertNull(viewModel.currentUser.value)
        assertNull(viewModel.currentRole.value)
        assertEquals("User", viewModel.currentUserName.value)
        assertEquals(AppThemeMode.DARK, store.preferencesFlow.first().themeMode)
        if (BuildConfig.DEBUG) {
            assertNull(dao.getUserByEmail(testEmail))
        }
    }

    @Test
    fun driverRouteTab_enableGpsWithoutPermission_showsProminentDisclosureDialog() {
        val app = ApplicationProvider.getApplicationContext<Context>() as Application
        val viewModel = AppViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                DriverRouteTab(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("driver_live_gps_btn")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("driver_location_disclosure_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("driver_location_disclosure_continue_btn").assertIsDisplayed()
    }

    @Test
    fun parentMeTab_deleteAccountButton_opensConfirmationDialog() {
        val app = ApplicationProvider.getApplicationContext<Context>() as Application
        val viewModel = AppViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                ParentMeTab(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("parent_delete_account_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("parent_delete_account_confirm_dialog").assertIsDisplayed()
    }

    @Test
    fun parentMeTab_deliveryChannelChips_updateViewModelChannel() {
        val app = ApplicationProvider.getApplicationContext<Context>() as Application
        val viewModel = AppViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                ParentMeTab(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("parent_channel_whatsapp")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals(NotificationDeliveryChannel.WHATSAPP, viewModel.notificationDeliveryChannel.value)
    }

    @Test
    fun adminFleetTab_showsCsvExportAndFeeFilterControls() {
        val app = ApplicationProvider.getApplicationContext<Context>() as Application
        val viewModel = AppViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                AdminFleetTab(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("admin_export_csv_button")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("admin_sync_supabase_button")
            .performScrollTo()
            .assertIsDisplayed()
        val paidFilter = composeTestRule.onNodeWithTag("admin_fee_filter_paid")
        // Scroll the fleet page to the horizontal filter row before scrolling within it.
        paidFilter.onParent().performScrollTo()
        paidFilter.performScrollTo().assertIsDisplayed()
    }
}
