package com.yanxu.android.ui.account

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.yanxu.android.theme.FarmhouseTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AccountLoginPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun loginStartsWithoutAccountInviteAndCanSwitchToRegistration() {
        compose.setContent {
            FarmhouseTheme {
                AccountLoginPage(false, error = null, onLogin = { _, _ -> }, onRegister = { _, _ -> }, onServerSettings = {})
            }
        }

        compose.onNodeWithTag("account-username").assertExists()
        compose.onNodeWithTag("account-password").assertExists()
        compose.onNodeWithTag("account-invite-code").assertDoesNotExist()
        compose.onNodeWithText("登录宴序").assertExists()
        compose.onNodeWithTag("account-mode-toggle").performClick()
        compose.onNodeWithTag("account-password-confirm").assertExists()
        compose.onNodeWithText("注册并登录").assertExists()
    }

    @Test fun matchingRegistrationPasswordSubmitsAndMismatchDoesNot() {
        var submitted = ""
        compose.setContent {
            FarmhouseTheme {
                AccountLoginPage(false, error = null, onLogin = { _, _ -> }, onRegister = { name, _ -> submitted = name }, onServerSettings = {})
            }
        }
        compose.onNodeWithTag("account-mode-toggle").performClick()
        compose.onNodeWithTag("account-username").performTextInput("小宴")
        compose.onNodeWithText("用 3–40 位字母、数字或 . _ -，开头用字母或数字").assertExists()
        compose.onNodeWithTag("account-password").performTextInput("short")
        compose.onNodeWithTag("account-password-confirm").performTextInput("short")
        compose.onNodeWithTag("account-submit").assertIsNotEnabled()
        compose.onNodeWithTag("account-username").performTextClearance()
        compose.onNodeWithTag("account-password").performTextClearance()
        compose.onNodeWithTag("account-password-confirm").performTextClearance()
        compose.onNodeWithTag("account-username").performTextInput("new-user")
        compose.onNodeWithTag("account-password").performTextInput("registration-password-12")
        compose.onNodeWithTag("account-password-confirm").performTextInput("different-password-12")
        compose.onNodeWithTag("account-submit").assertIsNotEnabled()
        compose.onNodeWithTag("account-submit").performClick()
        compose.runOnIdle { assertEquals("", submitted) }

        compose.onNodeWithTag("account-password-confirm").performTextClearance()
        compose.onNodeWithTag("account-password-confirm").performTextInput("registration-password-12")
        compose.onNodeWithTag("account-submit").performClick()
        compose.runOnIdle { assertEquals("new-user", submitted) }
    }

    @Test fun passwordVisibilityCanBeToggled() {
        compose.setContent {
            AccountLoginPage(false, error = null, onLogin = { _, _ -> }, onRegister = { _, _ -> }, onServerSettings = {})
        }
        compose.onNodeWithContentDescription("显示密码").performClick()
        compose.onNodeWithContentDescription("隐藏密码").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("显示密码").assertIsDisplayed()
    }
}
