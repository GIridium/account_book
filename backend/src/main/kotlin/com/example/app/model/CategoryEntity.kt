package com.example.app.model

import jakarta.persistence.*
import java.util.UUID

@Entity
@Table(name = "categories")
class CategoryEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(length = 50, nullable = false)
    val name: String,

    @Column(length = 64, nullable = false, unique = true, updatable = false)
    val code: String = "user.${UUID.randomUUID()}",

    @Column(length = 20, nullable = false)
    val type: String = "EXPENSE",

    @Column(length = 50)
    val icon: String? = null,

    // Null means system default category
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    val user: UserEntity? = null
)

