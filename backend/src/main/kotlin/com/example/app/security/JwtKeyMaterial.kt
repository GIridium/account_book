package com.example.app.security

import com.example.app.config.AuthProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

data class JwtKeyMaterial(
    val activeKid: String,
    val privateKey: RSAPrivateKey,
    val publicKeys: Map<String, RSAPublicKey>,
)

class JwtKeyMaterialLoader(
    private val properties: AuthProperties,
) {
    fun load(): JwtKeyMaterial {
        properties.validate()
        require(properties.jwtPublicKeys.map { it.kid }.distinct().size == properties.jwtPublicKeys.size) {
            "Authentication public key kids must be unique"
        }
        return try {
            val keyFactory = KeyFactory.getInstance("RSA")
            val privateKey = keyFactory.generatePrivate(
                PKCS8EncodedKeySpec(Base64.getDecoder().decode(properties.jwtPrivateKeyPkcs8))
            ) as RSAPrivateKey
            val publicKeys = properties.jwtPublicKeys.associate { configured ->
                configured.kid to (
                    keyFactory.generatePublic(
                        X509EncodedKeySpec(Base64.getDecoder().decode(configured.x509))
                    ) as RSAPublicKey
                )
            }
            require(privateKey.modulus.bitLength() >= MINIMUM_RSA_BITS) {
                "Authentication private RSA key must be at least 2048 bits"
            }
            require(publicKeys.values.all { it.modulus.bitLength() >= MINIMUM_RSA_BITS }) {
                "Authentication public RSA keys must be at least 2048 bits"
            }
            val activePublicKey = requireNotNull(publicKeys[properties.jwtActiveKid]) {
                "Active authentication kid is not trusted"
            }
            verifyPair(privateKey, activePublicKey)
            JwtKeyMaterial(properties.jwtActiveKid, privateKey, publicKeys)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid authentication RSA key configuration")
        }
    }

    private fun verifyPair(privateKey: RSAPrivateKey, publicKey: RSAPublicKey) {
        val probe = "account-book-auth-key-check".toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(probe)
            sign()
        }
        val valid = Signature.getInstance("SHA256withRSA").run {
            initVerify(publicKey)
            update(probe)
            verify(signature)
        }
        require(valid) { "Authentication RSA private key does not match active public key" }
    }

    private companion object {
        const val MINIMUM_RSA_BITS = 2048
    }
}

@Configuration(proxyBeanMethods = false)
class JwtKeyMaterialConfiguration {
    @Bean
    @Profile("!test")
    fun jwtKeyMaterial(properties: AuthProperties): JwtKeyMaterial =
        JwtKeyMaterialLoader(properties).load()
}
