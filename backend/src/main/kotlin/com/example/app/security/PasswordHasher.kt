package com.example.app.security

interface PasswordHasher {
    fun hash(rawPassword: String): String
    fun matches(rawPassword: String, encodedPassword: String): Boolean
}
