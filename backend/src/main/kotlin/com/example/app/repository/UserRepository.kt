package com.example.app.repository

import com.example.app.model.UserEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

@Repository
interface UserRepository : JpaRepository<UserEntity, Long> {
    fun findByUsername(username: String): UserEntity?
    fun findByUsernameNormalized(usernameNormalized: String): UserEntity?
    fun findByEmailNormalized(emailNormalized: String): UserEntity?
    fun existsByUsernameNormalized(usernameNormalized: String): Boolean
    fun existsByEmailNormalized(emailNormalized: String): Boolean
}

