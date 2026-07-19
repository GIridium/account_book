package com.example.app.service

import com.example.app.config.AuthMailExecutorConfiguration
import com.example.app.config.AuthProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.springframework.http.HttpStatus
import org.mockito.Mockito.mock
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor

class AuthMailTaskDispatcherTest {
    @Test
    fun `dedicated executor is bounded named and aborts rejected work`() {
        val properties = properties(
            threads = 1,
            queueCapacity = 1,
            prefix = "auth-mail-test-",
        )
        val executor = AuthMailExecutorConfiguration().authMailTaskExecutor(properties)
        executor.initialize()
        val release = CountDownLatch(1)
        try {
            executor.execute { release.await() }
            executor.execute { }
            assertEquals(1, executor.corePoolSize)
            assertEquals(1, executor.maxPoolSize)
            assertEquals(1, executor.threadPoolExecutor.queue.remainingCapacity() + 1)
            assertEquals("auth-mail-test-", executor.threadNamePrefix)
            assertEquals(
                ThreadPoolExecutor.AbortPolicy::class.java,
                executor.threadPoolExecutor.rejectedExecutionHandler.javaClass,
            )
            val dispatcher = ExecutorAuthMailTaskDispatcher(
                executor,
                mock(AuthMailTaskProcessor::class.java),
            )
            val error = assertThrows(com.example.app.exception.AuthException::class.java) {
                dispatcher.enqueue(
                    AuthMailTask(AuthMailTaskType.VERIFICATION_RESEND, "a@example.com")
                )
            }
            assertUnavailable(error)
        } finally {
            release.countDown()
            executor.shutdown()
        }
    }

    @Test
    fun `dispatcher maps a closed executor to generic unavailable`() {
        val executor = AuthMailExecutorConfiguration().authMailTaskExecutor(
            properties(1, 1, "auth-mail-test-")
        )
        executor.initialize()
        executor.shutdown()
        val dispatcher = ExecutorAuthMailTaskDispatcher(
            executor,
            mock(AuthMailTaskProcessor::class.java),
        )

        val error = assertThrows(com.example.app.exception.AuthException::class.java) {
            dispatcher.enqueue(AuthMailTask(AuthMailTaskType.PASSWORD_RESET, "a@example.com"))
        }
        assertUnavailable(error)
    }

    private fun assertUnavailable(error: com.example.app.exception.AuthException) {
        assertEquals("AUTH_ASYNC_UNAVAILABLE", error.code)
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.status)
        assertEquals(
            "Unable to accept the request at this time. Please try again later.",
            error.message,
        )
    }

    private fun properties(
        threads: Int,
        queueCapacity: Int,
        prefix: String,
    ) = AuthProperties(
        jwtIssuer = "issuer",
        jwtAudience = "audience",
        jwtActiveKid = "kid",
        jwtPrivateKeyPkcs8 = "key",
        jwtPublicKeys = listOf(AuthProperties.TrustedPublicKey("kid", "key")),
        codePepper = "code-pepper-with-at-least-32-bytes",
        rateLimitPepper = "rate-pepper-with-at-least-32-bytes",
        mailFrom = "noreply@example.com",
        mailTaskThreads = threads,
        mailTaskQueueCapacity = queueCapacity,
        mailTaskThreadNamePrefix = prefix,
    )
}
