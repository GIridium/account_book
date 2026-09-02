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

    @Test
    fun verificationCodeAcceptsExactlySixAsciiDigits() {
        assertNull(AuthInputValidation.verificationCode("012345"))
        listOf("", "12345", "1234567", " 12345", "12345 ", "１２３４５６", "12345a", "12345-")
            .forEach { value ->
                assertEquals(
                    AuthFieldError.VERIFICATION_CODE_INVALID,
                    AuthInputValidation.verificationCode(value),
                )
            }
    }

    @Test
    fun confirmationRequiresAValueAndExactPasswordMatch() {
        assertEquals(AuthFieldError.CONFIRM_PASSWORD_REQUIRED, AuthInputValidation.confirmation("", "abcdefghij"))
        assertEquals(AuthFieldError.PASSWORD_MISMATCH, AuthInputValidation.confirmation("abcdefghik", "abcdefghij"))
        assertNull(AuthInputValidation.confirmation("abcdefghij", "abcdefghij"))
    }
}
