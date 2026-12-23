package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.models.UserRole
import com.example.screens.LoginHelp
import com.example.screens.StaffManagement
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

    @Test fun adminCanRequestRegistration() {
        login(UserRole.ADMIN)
        ui.onNodeWithTag("request_school").performClick()
        ui.onNodeWithText("School name").assertExists()
        ui.onNodeWithText("Submit request").assertExists()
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
            androidx.compose.foundation.layout.Column { StaffManagement(drivers = false, owner = false) }
        } }
        ui.onNodeWithTag("review_schools").assertDoesNotExist()
        ui.onNodeWithText("View Parent School Code").assertExists()
    }
}
