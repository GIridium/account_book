package com.example.app.service

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class AuthMailTaskDispatcherTest {
    @Test
    fun `dedicated bounded dispatcher type exists`() {
        assertNotNull(Class.forName("com.example.app.service.AuthMailTaskDispatcher"))
    }
}
