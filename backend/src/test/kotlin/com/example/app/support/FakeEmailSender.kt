package com.example.app.support

import com.example.app.service.EmailSender
import java.util.concurrent.CopyOnWriteArrayList

class FakeEmailSender : EmailSender {
    data class Message(val email: String, val code: String, val type: Type)
    enum class Type { VERIFICATION, PASSWORD_RESET }

    val messages = CopyOnWriteArrayList<Message>()
    @Volatile var failVerification = false
    @Volatile var failPasswordReset = false

    override fun sendVerificationCode(email: String, code: String) {
        if (failVerification) throw IllegalStateException("test mail failure")
        messages += Message(email, code, Type.VERIFICATION)
    }

    override fun sendPasswordResetCode(email: String, code: String) {
        if (failPasswordReset) throw IllegalStateException("test mail failure")
        messages += Message(email, code, Type.PASSWORD_RESET)
    }

    fun reset() {
        messages.clear()
        failVerification = false
        failPasswordReset = false
    }
}
