package com.example.app.rate

import com.example.app.service.AuthRateLimitBucketTransaction
import com.example.app.service.AuthRateLimitCleanupJob
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class AuthRateLimitCleanupJobTest {
    @Test
    fun `cleanup stops after a short batch`() {
        val transaction = mock(AuthRateLimitBucketTransaction::class.java)
        `when`(transaction.deleteExpiredBatch(START, 100)).thenReturn(12)

        AuthRateLimitCleanupJob(transaction, Clock.fixed(START, ZoneOffset.UTC))
            .cleanExpiredBuckets()

        verify(transaction, times(1)).deleteExpiredBatch(START, 100)
    }

    @Test
    fun `cleanup stops after twenty full batches`() {
        val transaction = mock(AuthRateLimitBucketTransaction::class.java)
        `when`(transaction.deleteExpiredBatch(START, 100)).thenReturn(100)

        AuthRateLimitCleanupJob(transaction, Clock.fixed(START, ZoneOffset.UTC))
            .cleanExpiredBuckets()

        verify(transaction, times(20)).deleteExpiredBatch(START, 100)
    }

    @Test
    fun `cleanup stops when five second budget is exhausted`() {
        val transaction = mock(AuthRateLimitBucketTransaction::class.java)
        val clock = SequenceClock(
            ArrayDeque(listOf(START, START.plusSeconds(5)))
        )

        AuthRateLimitCleanupJob(transaction, clock).cleanExpiredBuckets()

        verify(transaction, never()).deleteExpiredBatch(START.plusSeconds(5), 100)
    }

    @Test
    fun `cleanup stops immediately after a failed batch`() {
        val transaction = mock(AuthRateLimitBucketTransaction::class.java)
        `when`(transaction.deleteExpiredBatch(START, 100))
            .thenThrow(IllegalStateException("test failure"))

        AuthRateLimitCleanupJob(transaction, Clock.fixed(START, ZoneOffset.UTC))
            .cleanExpiredBuckets()

        verify(transaction, times(1)).deleteExpiredBatch(START, 100)
    }

    private class SequenceClock(
        private val instants: ArrayDeque<Instant>,
    ) : Clock() {
        private var last = instants.first()

        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant =
            if (instants.isEmpty()) last else instants.removeFirst().also { last = it }
    }

    private companion object {
        val START: Instant = Instant.parse("2026-07-19T00:00:00Z")
    }
}
