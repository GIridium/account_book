package com.example.account_book.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthViewModelValidationTest {
    @Test
    fun loginAllowsNonEmptyHistoricalShortPasswords() {
        assertNull(AuthInputValidation.loginPassword("short"))
    }

    @Test
    fun loginIdentifierAndRegistrationFieldsAreValidatedLocally() {
        assertEquals(AuthFieldError.LOGIN_IDENTIFIER_REQUIRED, AuthInputValidation.loginIdentifier("  "))
        assertEquals(AuthFieldError.USERNAME_REQUIRED, AuthInputValidation.registrationUsername(""))
        assertEquals(AuthFieldError.EMAIL_REQUIRED, AuthInputValidation.email(" "))
    }
}
