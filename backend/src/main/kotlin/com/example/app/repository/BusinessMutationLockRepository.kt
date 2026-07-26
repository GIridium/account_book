package com.example.app.repository

import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository
import org.springframework.data.repository.query.Param
import java.util.UUID

interface BusinessMutationLockRepository : Repository<com.example.app.model.UserEntity, Long> {
    @Query(
        value = """
            SELECT pg_advisory_xact_lock(
                1415073347,
                hashtext(
                    concat_ws(
                        chr(31),
                        CAST(:userId AS text),
                        :bookKey,
                        CAST(:clientTransactionId AS text)
                    )
                )
            )
        """,
        nativeQuery = true,
    )
    fun lockTransactionCreate(
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
        @Param("clientTransactionId") clientTransactionId: UUID,
    )

    @Query(
        value = """
            SELECT pg_advisory_xact_lock(
                1112884295,
                hashtext(
                    concat_ws(
                        chr(31),
                        CAST(:userId AS text),
                        :bookKey,
                        :categoryCode
                    )
                )
            )
        """,
        nativeQuery = true,
    )
    fun lockBudgetCreate(
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
        @Param("categoryCode") categoryCode: String,
    )
}
