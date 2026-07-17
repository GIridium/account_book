package com.example.app.service

import com.example.app.config.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Component

@Component
class ClientIpResolver(
    private val properties: AuthProperties,
) {
    fun resolve(request: HttpServletRequest): String {
        val remoteAddress = request.remoteAddr.orEmpty()
        if (remoteAddress !in properties.trustedProxyAddresses) {
            return remoteAddress
        }

        val forwarded = request.getHeader(FORWARDED_FOR_HEADER)
            ?.substringBefore(',')
            ?.trim()
            .orEmpty()
        return if (isIpLiteral(forwarded)) forwarded else remoteAddress
    }

    private fun isIpLiteral(value: String): Boolean =
        IPV4.matches(value) || IPV6.matches(value)

    private companion object {
        const val FORWARDED_FOR_HEADER = "X-Forwarded-For"
        val IPV4 = Regex(
            """(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}"""
        )
        val IPV6 = Regex("""[0-9A-Fa-f:]{2,45}""")
    }
}
