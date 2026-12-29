package com.geekchat.server.user.application.service

import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.UUID

/** The chat user of an SSA account. An account that has never used chat has none, so its first request makes one. */
@Service
class AccountUserService(
    private val userRepository: UserRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** A chat user who has withdrawn stays withdrawn: they are refused, not made again. */
    fun findOrCreate(accountId: Long, username: String): Either<ChatError, User> {
        val user = userRepository.findByAccountId(accountId) ?: create(accountId, username)
        return if (user.isActive()) Either.Right(user) else Either.Left(ChatError.AccountWithdrawn())
    }

    private fun create(accountId: Long, username: String): User {
        val user = User(
            id = UUID.randomUUID().toString(),
            nickname = username.take(User.MAX_NICKNAME_LENGTH),
            username = username.takeIf(User.USERNAME_PATTERN::matches),
            accountId = accountId,
        )
        if (userRepository.insertUnlessTaken(user)) {
            log.info("chat_user_created userId={} accountId={}", user.id, accountId)
            return user
        }

        // Taken is either the account, by another first request of the same person, or the username, by someone else.
        userRepository.findByAccountId(accountId)?.let { return it }
        log.warn("chat_user_created_without_username accountId={}: another chat user has that username", accountId)
        userRepository.insertUnlessTaken(user.copy(username = null))
        // Cannot be missing now. An exception and not a Left: the filter answers a Left with 401, and the client would log out.
        return checkNotNull(userRepository.findByAccountId(accountId)) { "No chat user for account $accountId" }
    }
}
