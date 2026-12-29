package com.geekchat.server.user.domain.repository

import com.geekchat.server.user.domain.model.AuthProvider
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserProvider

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
    fun existsByUsername(username: String): Boolean
    fun existsByEmailAndStatusActive(email: String): Boolean
}

interface UserProviderRepository {
    fun findByProviderAndProviderId(provider: AuthProvider, providerId: String): UserProvider?
    fun findByEmail(email: String): UserProvider?
    fun findAllByUserId(userId: String): List<UserProvider>
    fun save(userProvider: UserProvider): UserProvider
    fun deleteAllByUserId(userId: String)
}
