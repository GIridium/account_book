package com.example.account_book.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class RefreshSingleFlightTest {
    @Test
    fun fiftyWaitersShareOneRefreshAndCallerCancellationDoesNotCancelTheFlight() = runTest {
        val singleFlight = RefreshSingleFlight(backgroundScope)
        val key = RefreshFlightKey(USER_ID, 7)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val expected = RefreshRecovered(snapshot(generation = 8))

        val waiters = (0 until 50).map {
            async {
                singleFlight.execute(key) {
                    if (calls.incrementAndGet() == 1) entered.complete(Unit)
                    release.await()
                    expected
                }
            }
        }
        entered.await()
        waiters.first().cancelAndJoin()
        release.complete(Unit)

        waiters.drop(1).awaitAll().forEach { result -> assertSame(expected, result) }
        assertEquals(1, calls.get())
    }

    @Test
    fun completedFlightIsRemovedByIdentityAndASecondWaveCanStartOnce() = runTest {
        val singleFlight = RefreshSingleFlight(backgroundScope)
        val key = RefreshFlightKey(USER_ID, 11)
        val calls = AtomicInteger()

        repeat(2) { wave ->
            val expected = RefreshRecovered(snapshot(generation = 12L + wave))
            val results = (0 until 20).map {
                async { singleFlight.execute(key) { calls.incrementAndGet(); expected } }
            }.awaitAll()
            results.forEach { assertSame(expected, it) }
        }

        assertEquals(2, calls.get())
    }

    @Test
    fun flightKeyAndResultsHaveFixedRedactedStringRepresentations() {
        val key = RefreshFlightKey(USER_ID, 29)
        val recovered = RefreshRecovered(snapshot(generation = 30))
        val temporary = RefreshTemporarilyUnavailable(17)

        listOf(key.toString(), recovered.toString(), temporary.toString(), ReauthenticationRequired.toString())
            .forEach { rendered ->
                assertFalse(rendered.contains(USER_ID))
                assertFalse(rendered.contains("29"))
                assertFalse(rendered.contains(ACCESS_TOKEN))
            }
    }

    private fun snapshot(generation: Long): AuthorizationSnapshot = AccessSession.create(
        canonicalUserId = USER_ID,
        accessToken = ACCESS_TOKEN,
        generation = generation,
        sessionId = SESSION_ID,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    ).authorizationSnapshot()

    private companion object {
        const val USER_ID = "00000000-0000-4000-8000-000000000141"
        const val SESSION_ID = "00000000-0000-4000-8000-000000000142"
        const val ACCESS_TOKEN = "task14-access-secret-marker"
    }
}
