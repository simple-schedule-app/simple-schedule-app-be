package com.geekchat.server.user.infrastructure.persistence.entity
import com.geekchat.server.common.infrastructure.persistence.entity.SoftDeletableJpaEntity

import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserRole
import com.geekchat.server.user.domain.model.UserStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * Notes:
 * - Table renamed from `"user"` (PostgreSQL quoted) → `users` (MySQL friendly).
 * - `@SQLRestriction("deleted_at IS NULL")` removed: withdrawal uses `status` enum
 *   so that `@ManyToOne` joins from Message/ChatRoomMember don't break.
 * - `deleted_at` column inherited from SoftDeletableJpaEntity is kept for schema
 *   compatibility but not used.
 */
@Entity
@Table(
    name = "users",
    indexes = [Index(name = "idx_user_username", columnList = "username")],
)
class UserJpaEntity(
    id: String = UUID.randomUUID().toString(),

    @Column(nullable = false, length = 20)
    var nickname: String = "",

    @Column(unique = true, length = 20)
    var username: String? = null,

    @Column
    var email: String? = null,

    @Column(name = "profile_image_url", length = 1024)
    var profileImageUrl: String? = null,

    @Column(name = "password_hash")
    var passwordHash: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: UserStatus = UserStatus.ACTIVE,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var role: UserRole = UserRole.USER,

    createdAt: Instant = Instant.now(),
    updatedAt: Instant = Instant.now(),
    deletedAt: Instant? = null,

    // Not updatable: save() writes back the whole row it read, and could undo a link made in between.
    @Column(name = "account_id", unique = true, updatable = false)
    var accountId: Long? = null,
) : SoftDeletableJpaEntity(id, createdAt, updatedAt, deletedAt) {

    fun toDomain(): User = User(
        id = id,
        nickname = nickname,
        username = username,
        email = email,
        profileImageUrl = profileImageUrl,
        passwordHash = passwordHash,
        status = status,
        role = role,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        accountId = accountId,
    )

    companion object {
        fun fromDomain(user: User): UserJpaEntity = UserJpaEntity(
            id = user.id,
            nickname = user.nickname,
            username = user.username,
            email = user.email,
            profileImageUrl = user.profileImageUrl,
            passwordHash = user.passwordHash,
            status = user.status,
            role = user.role,
            createdAt = user.createdAt,
            updatedAt = user.updatedAt,
            deletedAt = user.deletedAt,
            accountId = user.accountId,
        )
    }
}
