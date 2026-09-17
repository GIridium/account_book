package com.example.account_book.ui.auth

import java.text.Normalizer

internal enum class AuthFieldError(val message: String) {
    LOGIN_IDENTIFIER_REQUIRED("请输入邮箱或用户名。"),
    USERNAME_REQUIRED("请输入用户名。"),
    USERNAME_TOO_SHORT("用户名至少需要3个字符。"),
    USERNAME_TOO_LONG("用户名不能超过50个字符。"),
    EMAIL_REQUIRED("请输入邮箱。"),
    PASSWORD_REQUIRED("请输入密码。"),
    PASSWORD_TOO_SHORT("密码至少需要10个字符。"),
    PASSWORD_TOO_LONG("密码不能超过128个字符。"),
    CONFIRM_PASSWORD_REQUIRED("请再次输入密码。"),
    PASSWORD_MISMATCH("两次输入的密码不一致。"),
    VERIFICATION_CODE_INVALID("请输入6位数字验证码。"),
}

internal object AuthInputValidation {
    fun loginIdentifier(value: String): AuthFieldError? =
        AuthFieldError.LOGIN_IDENTIFIER_REQUIRED.takeIf { value.isBlank() }

    fun loginPassword(value: String): AuthFieldError? =
        AuthFieldError.PASSWORD_REQUIRED.takeIf { value.isEmpty() }

    fun registrationUsername(value: String): AuthFieldError? {
        val candidate = Normalizer.normalize(value, Normalizer.Form.NFKC).trim()
        if (candidate.isEmpty()) return AuthFieldError.USERNAME_REQUIRED
        return when (candidate.codePointCount(0, candidate.length)) {
            in 0..2 -> AuthFieldError.USERNAME_TOO_SHORT
            in 51..Int.MAX_VALUE -> AuthFieldError.USERNAME_TOO_LONG
            else -> null
        }
    }

    fun email(value: String): AuthFieldError? =
        AuthFieldError.EMAIL_REQUIRED.takeIf { value.isBlank() }

    fun newPassword(value: String): AuthFieldError? {
        if (value.isEmpty()) return AuthFieldError.PASSWORD_REQUIRED
        return when (value.codePointCount(0, value.length)) {
            in 0..9 -> AuthFieldError.PASSWORD_TOO_SHORT
            in 129..Int.MAX_VALUE -> AuthFieldError.PASSWORD_TOO_LONG
            else -> null
        }
    }

    fun confirmation(value: String, password: String): AuthFieldError? = when {
        value.isEmpty() -> AuthFieldError.CONFIRM_PASSWORD_REQUIRED
        value != password -> AuthFieldError.PASSWORD_MISMATCH
        else -> null
    }

    fun verificationCode(value: String): AuthFieldError? =
        AuthFieldError.VERIFICATION_CODE_INVALID.takeUnless { ASCII_CODE.matches(value) }

    private val ASCII_CODE = Regex("[0-9]{6}")
}
