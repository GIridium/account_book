package com.example.app.controller

import com.example.app.dto.RegisterRequest
import com.example.app.dto.ResendVerificationRequest
import com.example.app.dto.VerifyEmailRequest
import com.example.app.dto.AuthTokenResponse
import com.example.app.dto.GenericAcceptedResponse
import com.example.app.dto.LoginRequest
import com.example.app.dto.RefreshRequest
import com.example.app.dto.ChangePasswordRequest
import com.example.app.dto.ForgotPasswordRequest
import com.example.app.dto.ResetPasswordRequest
import com.example.app.service.PasswordService
import com.example.app.dto.UserResponse
import com.example.app.service.AuthService
import com.example.app.service.ClientIpResolver
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/auth")
class AuthController(
    private val authService: AuthService,
    private val clientIpResolver: ClientIpResolver,
    private val passwordService: PasswordService,
) {
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(
        @Valid @RequestBody request: RegisterRequest,
        servletRequest: HttpServletRequest,
    ): UserResponse = authService.register(request, clientIpResolver.resolve(servletRequest))

    @PostMapping("/verify-email")
    fun verifyEmail(
        @Valid @RequestBody request: VerifyEmailRequest,
        servletRequest: HttpServletRequest,
    ): AuthTokenResponse = authService.verifyEmail(request, clientIpResolver.resolve(servletRequest))

    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun resendVerification(
        @Valid @RequestBody request: ResendVerificationRequest,
        servletRequest: HttpServletRequest,
    ): GenericAcceptedResponse {
        authService.resendVerification(request, clientIpResolver.resolve(servletRequest))
        return GenericAcceptedResponse()
    }

    @PostMapping("/login")
    fun login(
        @Valid @RequestBody request: LoginRequest,
        servletRequest: HttpServletRequest,
    ): AuthTokenResponse = authService.login(request, clientIpResolver.resolve(servletRequest))

    @GetMapping("/me")
    fun me(): UserResponse = authService.me()

    @PostMapping("/refresh")
    fun refresh(
        @Valid @RequestBody request: RefreshRequest,
        servletRequest: HttpServletRequest,
    ): AuthTokenResponse = authService.refresh(request, clientIpResolver.resolve(servletRequest))

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout() = passwordService.logout()

    @PostMapping("/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logoutAll() = passwordService.logoutAll()

    @PostMapping("/change-password")
    fun changePassword(
        @Valid @RequestBody request: ChangePasswordRequest,
    ): AuthTokenResponse = passwordService.changePassword(request)

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun forgotPassword(
        @Valid @RequestBody request: ForgotPasswordRequest,
        servletRequest: HttpServletRequest,
    ): GenericAcceptedResponse {
        passwordService.forgotPassword(request, clientIpResolver.resolve(servletRequest))
        return GenericAcceptedResponse()
    }

    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetPassword(
        @Valid @RequestBody request: ResetPasswordRequest,
        servletRequest: HttpServletRequest,
    ) = passwordService.resetPassword(request, clientIpResolver.resolve(servletRequest))
}
