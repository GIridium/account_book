package com.example.account_book.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordRecoveryPolicyTest {
    private var now = 1_000_000_000L
    private val policy = PasswordRecoveryPolicy { now }

    @Test
    fun acceptedRequestCreatesExactlySixtySecondMonotonicGate() {
        policy.accepted()
        assertEquals(60, policy.remainingSeconds())
        assertFalse(policy.canSend())
        now += 60_000_000_000L
        assertEquals(0, policy.remainingSeconds())
        assertTrue(policy.canSend())
    }

    @Test
    fun strictRetryAfterExtendsButNeverShortensTheClientGate() {
        policy.accepted()
        assertEquals(RetryAfterResult.Accepted, policy.rateLimited("120"))
        assertEquals(120, policy.remainingSeconds())
        now += 10_000_000_000L
        assertEquals(RetryAfterResult.Accepted, policy.rateLimited("1"))
        assertEquals(110, policy.remainingSeconds())
    }

    @Test
    fun invalidRetryAfterNeverCrashesOrCreatesAnUnboundedWait() {
        listOf(null, "", "0", "-1", "+1", "1.5", " 60", "６０", Long.MAX_VALUE.toString())
            .forEach { assertEquals(RetryAfterResult.Invalid, policy.rateLimited(it)) }
        assertTrue(policy.canSend())
    }

    @Test
    fun messageRoundsUpAndUsesMinutesAndSeconds() {
        assertEquals("请求次数较多，请在 2 分 1 秒后重试。", PasswordRecoveryPolicy.waitMessage(121))
    }

    @Test
    fun serverWaitAndSuccessfulClientWaitRemainIndependentAndUseTheLaterDeadline() {
        assertEquals(RetryAfterResult.Accepted, policy.rateLimited("121"))
        assertEquals(121, policy.remainingSeconds())

        now += 1_000_000_000L
        policy.accepted()
        assertEquals(120, policy.remainingSeconds())
        assertFalse(policy.canSend())

        now += 120_000_000_000L
        assertEquals(0, policy.remainingSeconds())
        assertTrue(policy.canSend())
    }

    @Test
    fun malformedRateLimitDoesNotCreateOrResetTheSuccessfulRequestGate() {
        policy.accepted()
        now += 10_000_000_000L
        assertEquals(RetryAfterResult.Invalid, policy.rateLimited("not-seconds"))
        assertEquals(50, policy.remainingSeconds())
        assertFalse(policy.serverWaitActive())
    }
}
