package com.example.account_book.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthInputValidationTest {
    @Test
    fun newPasswordUsesUnicodeCodePointsAndExactBoundaries() {
        assertEquals(AuthFieldError.PASSWORD_TOO_SHORT, AuthInputValidation.newPassword("a".repeat(9)))
        assertNull(AuthInputValidation.newPassword("a".repeat(10)))
        assertNull(AuthInputValidation.newPassword("\uD83D\uDE00".repeat(10)))
        assertNull(AuthInputValidation.newPassword("a".repeat(128)))
        assertEquals(AuthFieldError.PASSWORD_TOO_LONG, AuthInputValidation.newPassword("a".repeat(129)))
    }

    @Test
    fun emptyPasswordsHaveAStableFieldError() {
        assertEquals(AuthFieldError.PASSWORD_REQUIRED, AuthInputValidation.newPassword(""))
        assertEquals(AuthFieldError.PASSWORD_REQUIRED, AuthInputValidation.loginPassword(""))
    }
}
