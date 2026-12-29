package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.models.UserRole
import com.example.screens.LoginHelp
import com.example.screens.StaffManagement
import com.example.screens.SchoolEntryButton
import com.example.screens.SchoolForm
import com.example.screens.VerificationControls
import com.example.viewmodel.EnrollmentState
import com.example.viewmodel.SchoolDetails
import com.example.viewmodel.verifiedClaims
import org.junit.Assert.*
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StaffAccessTest {
    @get:Rule val ui = createComposeRule()

    private fun login(role: UserRole) {
        ui.setContent { MyApplicationTheme {
            androidx.compose.foundation.layout.Column { LoginHelp(role, "") }
        } }
    }

    @Test fun driverCanActivateButCannotRequestSchool() {
        login(UserRole.DRIVER)
        ui.onNodeWithTag("request_school").assertDoesNotExist()
        ui.onNodeWithTag("activate_account").performClick()
        ui.onNodeWithText("Send link").performClick()
        ui.onNodeWithText("Enter a valid email address.").assertExists()
    }

    @Test fun registrationIsPublicAndIndependentOfTheStaffRole() {
        var opened = false
        ui.setContent { MyApplicationTheme { SchoolEntryButton { opened = true } } }
        ui.onNodeWithTag("open_school").performClick()
        assertTrue(opened)
    }

    @Test fun verificationRequiresTheSameAddressAndBooleanClaim() {
        val email = "school@example.org"
        val claims = mapOf("email" to email, "email_verified" to true)
        assertTrue(verifiedClaims(email, claims))
        assertFalse(verifiedClaims("other@example.org", claims))
        assertFalse(verifiedClaims(email, claims + ("email_verified" to false)))
        assertFalse(verifiedClaims(email, claims + ("email_verified" to "true")))
        assertFalse(verifiedClaims(email, emptyMap()))
    }

    @Test fun canCheckVerificationDuringResendCooldown() {
        var checked = false
        ui.setContent { MyApplicationTheme {
            androidx.compose.foundation.layout.Column {
                VerificationControls(EnrollmentState(cooldown = 30), { fail() }, { checked = true })
            }
        } }
        ui.onNodeWithTag("send_verification").assertIsNotEnabled()
        ui.onNodeWithTag("check_email").performClick()
        assertTrue(checked)
    }

    @Test fun pendingDetailsCanBeCorrectedAndRegistered() {
        var submitted: SchoolDetails? = null
        ui.setContent { MyApplicationTheme {
            androidx.compose.foundation.layout.Column {
                SchoolForm(EnrollmentState(verified = true, loaded = true,
                    application = SchoolDetails("Test School", "A. Admin"))) { school, admin ->
                    submitted = SchoolDetails(school, admin)
                }
            }
        } }
        ui.onNodeWithTag("school_name").performTextClearance()
        ui.onNodeWithTag("save_school").assertIsNotEnabled()
        ui.onNodeWithTag("school_name").performTextInput("  New School  ")
        ui.onNodeWithTag("save_school").performClick()
        assertEquals(SchoolDetails("New School", "A. Admin"), submitted)
    }

    @Test fun parentCanResetWithoutStaffActions() {
        login(UserRole.PARENT)
        ui.onNodeWithTag("activate_account").assertDoesNotExist()
        ui.onNodeWithTag("request_school").assertDoesNotExist()
        ui.onNodeWithTag("forgot_password").performClick()
        ui.onNodeWithText("Send link").assertExists()
    }

    @Test fun ordinarySchoolAdminCannotReviewApplications() {
        ui.setContent { MyApplicationTheme {
            androidx.compose.foundation.layout.Column { StaffManagement(drivers = false) }
        } }
        ui.onNodeWithTag("review_schools").assertDoesNotExist()
        ui.onNodeWithText("View Parent School Code").assertExists()
    }
}
