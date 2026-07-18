package com.example.app.support

import com.example.app.security.JwtKeyMaterial
import com.example.app.service.AuthRateLimiter
import com.example.app.service.EmailSender
import com.example.app.service.AuthMailTaskProcessor
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey

@TestConfiguration(proxyBeanMethods = false)
class TestAuthConfiguration {
    @Bean
    @Primary
    fun testJwtKeyMaterial(): JwtKeyMaterial {
        val pair = KeyPairGenerator.getInstance("RSA")
            .apply { initialize(2048) }
            .generateKeyPair()
        return JwtKeyMaterial(
            activeKid = "test-key",
            privateKey = pair.private as RSAPrivateKey,
            publicKeys = mapOf("test-key" to pair.public as RSAPublicKey),
        )
    }

    @Bean
    @Primary
    fun testAuthRateLimiter(): TestAuthRateLimiter = TestAuthRateLimiter()

    @Bean
    @Primary
    fun fakeEmailSender(): FakeEmailSender = FakeEmailSender()

    @Bean
    @Primary
    fun testAuthMailTaskDispatcher(
        processor: AuthMailTaskProcessor,
    ): TestAuthMailTaskDispatcher = TestAuthMailTaskDispatcher(processor)
}
