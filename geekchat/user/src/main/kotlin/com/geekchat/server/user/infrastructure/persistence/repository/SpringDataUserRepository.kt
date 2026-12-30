package com.geekchat.server.user.infrastructure.persistence.repository

import com.geekchat.server.user.infrastructure.persistence.entity.UserJpaEntity
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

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

    @Modifying
    @Query("UPDATE UserJpaEntity u SET u.nickname = :nickname, u.updatedAt = :now WHERE u.id = :id AND u.status = 'ACTIVE'")
    fun updateNickname(id: String, nickname: String, now: Instant): Int

    // Its own transaction, ended before the adapter catches the unique constraint: a transaction around that catch
    // could not commit any more.
    @Transactional
    @Modifying
    @Query("UPDATE UserJpaEntity u SET u.username = :username, u.updatedAt = :now WHERE u.id = :id AND u.status = 'ACTIVE'")
    fun updateUsername(id: String, username: String, now: Instant): Int

    fun findFirstByEmail(email: String): UserJpaEntity?

    @Query("SELECT u FROM UserJpaEntity u WHERE LOWER(u.nickname) LIKE LOWER(CONCAT('%', :query, '%')) AND u.id <> :excludeUserId AND u.status = 'ACTIVE'")
    fun searchByNickname(query: String, excludeUserId: String): List<UserJpaEntity>

    fun existsByUsername(username: String): Boolean

    fun existsByEmailAndStatus(email: String, status: UserStatus): Boolean
}
