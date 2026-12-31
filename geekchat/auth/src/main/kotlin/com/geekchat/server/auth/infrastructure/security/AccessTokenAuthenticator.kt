package com.geekchat.server.auth.infrastructure.security

import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.application.service.AccountUserService
import org.springframework.stereotype.Component
import java.time.Instant

/** Who a validated access token stands for. A WebSocket opened with it is closed at [expiresAt]. */
data class AuthenticatedUser(val userId: String, val role: String, val expiresAt: Instant)

/** Who sent this access token, for REST and WebSocket alike. Only SSA issues them. */
@Component
class AccessTokenAuthenticator(
    private val ssaTokenVerifier: SsaTokenVerifier,
    private val accountUserService: AccountUserService,
) {
    // The token's role is SSA's (student, tutor, parent) and says nothing about chat: the role comes from our own user.
    fun authenticate(token: String): Either<ChatError, AuthenticatedUser> =
        ssaTokenVerifier.verify(token).flatMap { identity ->
            accountUserService.findOrCreate(identity.accountId, identity.username)
                .map { user -> AuthenticatedUser(user.id, user.role.name, identity.expiresAt) }
        }
}
