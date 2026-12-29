package com.geekchat.server.user.infrastructure.persistence.repository

import com.geekchat.server.user.infrastructure.persistence.entity.UserJpaEntity
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface SpringDataUserRepository : JpaRepository<UserJpaEntity, String> {
    fun findByUsername(username: String): UserJpaEntity?

    fun findByAccountId(accountId: Long): UserJpaEntity?

    // Two first requests of one account come together (REST and WebSocket). The second waits here for the first and then
    // stores nothing. A save() would fail on the unique constraint instead, and log an error for a normal case.
    // A new column that such a user needs has to be added here too.
    @Modifying
    @Query(
        nativeQuery = true,
        value = """
        INSERT INTO {h-schema}users (id, account_id, nickname, username, role, status, created_at, updated_at)
        VALUES (
            :#{#u.id}, :#{#u.accountId}, :#{#u.nickname}, CAST(:#{#u.username} AS varchar),
            :#{#u.role.name}, :#{#u.status.name}, :#{#u.createdAt}, :#{#u.updatedAt}
        ) ON CONFLICT DO NOTHING
        """,
    )
    fun insertUnlessTaken(u: User): Int

    fun findFirstByEmail(email: String): UserJpaEntity?

    @Query("SELECT u FROM UserJpaEntity u WHERE LOWER(u.nickname) LIKE LOWER(CONCAT('%', :query, '%')) AND u.id <> :excludeUserId AND u.status = 'ACTIVE'")
    fun searchByNickname(query: String, excludeUserId: String): List<UserJpaEntity>

    fun existsByUsername(username: String): Boolean

    fun existsByEmailAndStatus(email: String, status: UserStatus): Boolean
}
