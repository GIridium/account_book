package com.example.app.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID
import java.security.MessageDigest

@Entity
@Table(name = "auth_sessions")
class AuthSessionEntity(
    @Id
    val id: UUID = UUID.randomUUID(),

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    val user: UserEntity,

    @Column(name = "device_id_hash", nullable = false)
    val deviceIdHash: ByteArray,

    @Column(name = "device_name", length = 100, nullable = false)
    val deviceName: String,

    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,

    @Column(name = "last_used_at", nullable = false)
    var lastUsedAt: Instant,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant,

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "revoke_reason", length = 32)
    var revokeReason: SessionRevokeReason? = null,
) {
    fun belongsToDevice(candidateHash: ByteArray): Boolean =
        MessageDigest.isEqual(deviceIdHash, candidateHash)
}
