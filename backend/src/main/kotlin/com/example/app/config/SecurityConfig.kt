package com.example.app.config

import com.example.app.security.AuthAccessDeniedHandler
import com.example.app.security.AuthAuthenticationEntryPoint
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties::class)
class SecurityConfig(
    private val properties: AuthProperties,
    private val authenticationEntryPoint: AuthAuthenticationEntryPoint,
    private val accessDeniedHandler: AuthAccessDeniedHandler,
) {
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        if (properties.requireHttps) {
            http.requiresChannel { channels ->
                channels.requestMatchers("/api/**").requiresSecure()
            }
        }
        return http
            .csrf { it.disable() }
            .formLogin { it.disable() }
            .httpBasic { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .exceptionHandling {
                it.authenticationEntryPoint(authenticationEntryPoint)
                it.accessDeniedHandler(accessDeniedHandler)
            }
            .authorizeHttpRequests {
                it.requestMatchers("/api/health").permitAll()
                it.requestMatchers(
                    "/api/auth/register",
                    "/api/auth/verify-email",
                    "/api/auth/resend-verification",
                    "/api/auth/login",
                    "/api/auth/refresh",
                    "/api/auth/forgot-password",
                    "/api/auth/reset-password",
                ).permitAll()
                it.requestMatchers(HttpMethod.GET, "/api/categories").hasAuthority("SCOPE_account:read")
                it.requestMatchers("/api/categories", "/api/categories/**").denyAll()
                it.requestMatchers(HttpMethod.GET, "/api/**").hasAuthority("SCOPE_account:read")
                it.requestMatchers("/api/**").hasAuthority("SCOPE_account:write")
                it.anyRequest().permitAll()
            }
            .oauth2ResourceServer {
                it.jwt { }
                it.authenticationEntryPoint(authenticationEntryPoint)
                it.accessDeniedHandler(accessDeniedHandler)
            }
            .build()
    }
}
