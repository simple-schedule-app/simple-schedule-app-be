package com.geekchat.server.user.domain.repository

import com.geekchat.server.user.domain.model.AuthProvider
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserProvider
import java.time.Instant

interface UserRepository {
    fun findById(id: String): User?
    fun findActiveById(id: String): User?
    fun findByUsername(username: String): User?
    fun findByAccountId(accountId: Long): User?
    fun findByEmail(email: String): User?
    fun searchByNickname(query: String, excludeUserId: String, limit: Int = 10): List<User>
    fun searchByUsername(username: String, excludeUserId: String): User?
    fun save(user: User): User

    /**
     * Stores a new user of an SSA account, unless the account or the username already has one: then false, and nothing is
     * stored. Email, password, profile image and deletedAt are not stored: such a user starts without them.
     */
    fun insertUnlessTaken(user: User): Boolean

    /**
     * Stores only the nickname: a [save] would write back the whole row as it was read, and undo what changed meanwhile.
     * False if the user is no longer active; then nothing is stored.
     */
    fun updateNickname(userId: String, nickname: String, at: Instant): Boolean

    /**
     * Stores only the username, like [updateNickname]. Not to be called inside a transaction: after [UsernameUpdate.TAKEN]
     * that one could not commit any more.
     */
    fun updateUsername(userId: String, username: String, at: Instant): UsernameUpdate
    fun existsByUsername(username: String): Boolean
    fun existsByEmailAndStatusActive(email: String): Boolean
}

enum class UsernameUpdate { STORED, TAKEN, USER_NOT_ACTIVE }

interface UserProviderRepository {
    fun findByProviderAndProviderId(provider: AuthProvider, providerId: String): UserProvider?
    fun findByEmail(email: String): UserProvider?
    fun findAllByUserId(userId: String): List<UserProvider>
    fun save(userProvider: UserProvider): UserProvider
    fun deleteAllByUserId(userId: String)
}
