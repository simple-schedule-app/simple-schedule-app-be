package com.geekchat.server.auth.infrastructure.security

import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.application.service.AccountUserService
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * Who a validated access token stands for.
 *
 * [expiresAt] is set for SSA's tokens only: a WebSocket is closed at that moment. It is null for GeekChat's own. Those
 * live 15 minutes, and Android does not renew one for a socket that was closed over it. Once they are gone (S5), it
 * should no longer be nullable: a forgotten value would leave a session open for good.
 */
data class AuthenticatedUser(val userId: String, val role: String, val expiresAt: Instant? = null)

/**
 * Who sent this access token, for REST and WebSocket alike. Takes SSA's tokens and, until the clients have moved to
 * them (S5 of docs/plans/account-full-merge.md), GeekChat's own.
 */
@Component
class AccessTokenAuthenticator(
    private val jwtTokenProvider: JwtTokenProvider,
    private val ssaTokenVerifier: SsaTokenVerifier,
    private val accountUserService: AccountUserService,
) {
    fun authenticate(token: String): Either<ChatError, AuthenticatedUser> =
        if (ssaTokenVerifier.isSsaToken(token)) authenticateSsa(token) else jwtTokenProvider.validateToken(token)

    // The token's role is SSA's (student, tutor, parent) and says nothing about chat: the role comes from our own user.
    private fun authenticateSsa(token: String): Either<ChatError, AuthenticatedUser> =
        ssaTokenVerifier.verify(token).flatMap { identity ->
            accountUserService.findOrCreate(identity.accountId, identity.username)
                .map { user -> AuthenticatedUser(user.id, user.role.name, identity.expiresAt) }
        }
}
