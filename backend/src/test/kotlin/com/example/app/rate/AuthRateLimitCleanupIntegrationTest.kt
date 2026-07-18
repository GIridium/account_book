package com.example.app.rate

import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext

@PostgresIntegrationTest
class AuthRateLimitCleanupIntegrationTest {
    @Autowired
    private lateinit var applicationContext: ApplicationContext

    @Test
    fun `bounded rate limit cleanup bean is available`() {
        assertTrue(applicationContext.containsBean("authRateLimitCleanupJob"))
        assertTrue(applicationContext.containsBean("authRateLimitBucketTransaction"))
    }
}
