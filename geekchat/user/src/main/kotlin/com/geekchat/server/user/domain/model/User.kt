package com.geekchat.server.user.domain.model

import java.time.Instant

data class User(
    val id: String,
    val nickname: String,
    val username: String? = null,
    val email: String? = null,
    val profileImageUrl: String? = null,
    val passwordHash: String? = null,
    val status: UserStatus = UserStatus.ACTIVE,
    val role: UserRole = UserRole.USER,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
    val deletedAt: Instant? = null,
    /** The SSA account this user belongs to (`ssa.account.id`). At most one user per account. */
    val accountId: Long? = null,
) {
    companion object {
        const val MAX_NICKNAME_LENGTH = 20
        val USERNAME_PATTERN = Regex("^[a-z0-9_]{3,20}$")
    }

    fun withUsername(username: String): User {
        require(USERNAME_PATTERN.matches(username)) {
            "Username must be 3-20 characters, lowercase letters, numbers, and underscores only"
        }
        return copy(username = username, updatedAt = Instant.now())
    }

    /** The whitespace around [nickname] is dropped. */
    fun withUpdatedProfile(nickname: String): User {
        val name = nickname.trim()
        require(Nickname.isAllowed(name)) { "Nickname is not allowed" }
        return copy(nickname = name, updatedAt = Instant.now())
    }

    fun withPassword(hash: String): User =
        copy(passwordHash = hash, updatedAt = Instant.now())

    fun withRole(role: UserRole): User =
        copy(role = role, updatedAt = Instant.now())

    fun isAdmin(): Boolean = role == UserRole.ADMIN

    fun hasPassword(): Boolean = passwordHash != null

    fun isActive(): Boolean = status == UserStatus.ACTIVE

    /**
     * Anonymizes the user for withdrawal:
     * - Clears identifying fields (email, profileImageUrl, passwordHash)
     * - Replaces nickname with a deterministic placeholder
     * - Sets status to WITHDRAWN (login blocked)
     *
     * Messages and rooms are preserved (handled by service layer).
     */
    fun anonymize(): User {
        // 13-character prefix + 7 hex = 20, the nickname column's length (varchar(20)); 8 hex made withdrawal fail.
        val placeholder = "${Nickname.WITHDRAWN_PREFIX}${id.replace("-", "").take(7)}"
        return copy(
            nickname = placeholder,
            username = null,
            email = null,
            profileImageUrl = null,
            passwordHash = null,
            status = UserStatus.WITHDRAWN,
            updatedAt = Instant.now(),
        )
    }
}
