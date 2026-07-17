package com.example.app.service

interface EmailSender {
    fun sendVerificationCode(email: String, code: String)
    fun sendPasswordResetCode(email: String, code: String)
}
