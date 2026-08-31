package com.example.account_book.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessSessionTokenValidationTest {
    @Test
    fun accessSessionRejectsEveryInvalidRawAccessTokenForm() {
        invalidTokens().forEach { token ->
            assertTrue(runCatching { session(token) }.isFailure)
        }
    }

    @Test
    fun accessSessionAcceptsJwtAndOpaqueRawAccessTokens() {
        listOf(
            "header.payload.signature",
            "opaque_access-token_123._-",
        ).forEach { token ->
            assertEquals(USER_ID, session(token).canonicalUserId)
        }
    }

    private fun session(accessToken: String): AccessSession = AccessSession.create(
        canonicalUserId = USER_ID,
        accessToken = accessToken,
        generation = 0,
        sessionId = SESSION_ID,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    )

    private fun invalidTokens(): List<String> = listOf(
        "",
        "   ",
        " access-token",
        "access-token ",
        "access token",
        "access\u0001token",
        "access\r\ntoken",
        "Bearer access-token",
        "bEaReR access-token",
        "é".repeat(AccessSession.MAX_TOKEN_BYTES / 2 + 1),
    )

    private companion object {
        const val USER_ID = "2600101"
        const val SESSION_ID = "00000000-0000-4000-8000-000000002601"
    }
}
