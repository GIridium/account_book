package com.example.account_book.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectivityObserverTest {
    @Test
    fun `missing network state permission fails with a fixed redacted diagnostic`() {
        val failure = runCatching {
            readNetworkStateOrThrow {
                throw SecurityException("sensitive platform detail")
            }
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals(NETWORK_STATE_PERMISSION_REQUIRED, failure?.message)
        assertNull(failure?.cause)
    }
}
