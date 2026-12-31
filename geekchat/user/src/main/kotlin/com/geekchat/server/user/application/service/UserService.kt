package com.geekchat.server.user.application.service

import com.geekchat.server.user.domain.repository.SsaAccountRepository
import com.geekchat.server.user.domain.repository.UserRepository
import com.geekchat.server.user.domain.repository.UsernameUpdate
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.domain.model.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class UserService(
    private val userRepository: UserRepository,
    private val ssaAccountRepository: SsaAccountRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun getUser(userId: String): Either<ChatError, User> =
        userRepository.findById(userId)?.let { Either.Right(it) } ?: Either.Left(ChatError.UserNotFound(userId))

    fun searchUsers(query: String, currentUserId: String): Either<ChatError, List<User>> {
        if (query.isBlank()) {
            return Either.Right(emptyList())
        }

        val results = if (query.startsWith("@")) {
            val username = query.removePrefix("@")
            val user = userRepository.searchByUsername(username, currentUserId)
            if (user != null) listOf(user) else emptyList()
        } else {
            userRepository.searchByNickname(query, currentUserId, limit = 10)
        }

        return Either.Right(results)
    }

    fun setNickname(userId: String, nickname: String): Either<ChatError, User> {
        val user = userRepository.findById(userId)
            ?: return Either.Left(ChatError.UserNotFound(userId))

        val updated = try {
            user.withUpdatedProfile(nickname)
        } catch (_: IllegalArgumentException) {
            return Either.Left(ChatError.InvalidNickname())
        }

        if (updated.nickname == user.nickname) {
            return Either.Right(user)
        }
        if (!userRepository.updateNickname(userId, updated.nickname, updated.updatedAt)) {
            return Either.Left(ChatError.AccountWithdrawn())
        }
        log.info("chat_nickname_changed userId={}", userId)
        return Either.Right(updated)
    }

    /** Another SSA account's login id counts as taken, also while that member has no chat user yet. */
    fun setUsername(userId: String, username: String): Either<ChatError, User> {
        val user = userRepository.findById(userId)
            ?: return Either.Left(ChatError.UserNotFound(userId))

        if (user.username == username) {
            return Either.Right(user)
        }

        if (userRepository.existsByUsername(username) ||
            ssaAccountRepository.isLoginIdOfAnotherAccount(username, user.accountId)
        ) {
            return Either.Left(ChatError.UsernameAlreadyTaken(username))
        }

        val updated = try {
            user.withUsername(username)
        } catch (_: IllegalArgumentException) {
            return Either.Left(ChatError.InvalidUsername())
        }

        return when (userRepository.updateUsername(userId, username, updated.updatedAt)) {
            UsernameUpdate.STORED -> {
                log.info("chat_username_changed userId={}", userId)
                Either.Right(updated)
            }
            UsernameUpdate.TAKEN -> Either.Left(ChatError.UsernameAlreadyTaken(username))
            UsernameUpdate.USER_NOT_ACTIVE -> Either.Left(ChatError.AccountWithdrawn())
        }
    }
}
