package com.example.app.auth

import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext

@PostgresIntegrationTest
class AuthAsyncMailApiTest {
    @Autowired
    private lateinit var applicationContext: ApplicationContext

    @Test
    fun `bounded authentication mail executor is available`() {
        assertTrue(applicationContext.containsBean("authMailTaskExecutor"))
    }
}
