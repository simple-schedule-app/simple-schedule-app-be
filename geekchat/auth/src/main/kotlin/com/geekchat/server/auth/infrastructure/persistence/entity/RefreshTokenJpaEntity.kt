package com.geekchat.server.auth.infrastructure.persistence.entity
import com.geekchat.server.user.infrastructure.persistence.entity.UserJpaEntity
import com.geekchat.server.common.infrastructure.persistence.entity.BaseJpaEntity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant
import java.util.UUID

/**
 * Not used any more: tokens are SSA's. The table is still there, and FlywayNewDatabaseTest wants an entity for every
 * table, so this goes together with the table (S6 of docs/plans/account-full-merge.md).
 */
@Entity
@Table(
    name = "refresh_token",
    uniqueConstraints = [UniqueConstraint(columnNames = ["token"])],
)
class RefreshTokenJpaEntity(
    id: String = UUID.randomUUID().toString(),

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    var user: UserJpaEntity = UserJpaEntity(),

    @Column(nullable = false, unique = true, length = 64)
    var token: String = "",

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant = Instant.now(),

    createdAt: Instant = Instant.now(),
    updatedAt: Instant = Instant.now(),
) : BaseJpaEntity(id, createdAt, updatedAt)
