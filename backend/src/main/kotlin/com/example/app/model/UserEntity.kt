package com.example.app.model

import jakarta.persistence.*
import java.time.Instant
import java.util.Locale

@Entity
@Table(name = "users")
class UserEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(unique = true, length = 50, nullable = false)
    val username: String,

    @Column(name = "username_normalized", length = 50, nullable = false)
    val usernameNormalized: String = username.trim().lowercase(Locale.ROOT),

    @Column(length = 254)
    var email: String? = null,

    @Column(name = "email_normalized", length = 254)
    var emailNormalized: String? = null,

    @Column(name = "password_hash", nullable = false)
    var passwordHash: String,

    @Column(length = 50)
    var nickname: String? = null,

    @Column(name = "email_verified_at")
    var emailVerifiedAt: Instant? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "account_status", length = 32, nullable = false)
    var accountStatus: AccountStatus = AccountStatus.LEGACY,

    @Column(name = "password_changed_at", nullable = false)
    var passwordChangedAt: Instant = Instant.now(),

    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)

