package com.example.account_book.ui.auth

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.ui.theme.AccountBookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthSensitiveStateInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun recoveryEmailMayRestoreButCodeAndPasswordsNeverDo() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            AccountBookTheme(dynamicColor = false) {
                PasswordRecoveryScreen("", null, false, 0, {}, { _, _, _ -> }, {})
            }
        }
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput("restore@example.invalid")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CODE).performTextInput("123456")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_PASSWORD).performTextInput("password-value")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CONFIRMATION).performTextInput("password-value")

        restoration.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).assertTextContains("restore@example.invalid")
        listOf(
            AuthTestTags.RECOVERY_CODE,
            AuthTestTags.RECOVERY_PASSWORD,
            AuthTestTags.RECOVERY_CONFIRMATION,
        ).forEach { tag ->
            val text = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText]
            assertEquals("", text.text)
        }
    }
}
