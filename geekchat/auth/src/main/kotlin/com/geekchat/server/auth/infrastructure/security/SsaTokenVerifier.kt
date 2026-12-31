package com.geekchat.server.auth.infrastructure.security

import com.geekchat.server.common.config.AppProperties
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.JwsHeader
import io.jsonwebtoken.Jwts
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.security.PublicKey
import java.time.Instant
import java.util.Base64

/** Whose SSA account a token is for, and until when. */
data class SsaIdentity(val accountId: Long, val username: String, val expiresAt: Instant)

/**
 * Checks the access tokens SSA issues (docs/plans/account-full-merge.md M2, M3). SSA signs them with a private key
 * that only it has; here is only the public one, so this server can check a token but not make one.
 *
 * The names below are the contract with SSA's `TokenService`. It is another build, so they are written out on both sides.
 */
@Component
class SsaTokenVerifier(appProperties: AppProperties) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val keys: Map<String, PublicKey> = appProperties.ssa.publicKeysPath
        .takeIf { it.isNotBlank() }
        ?.let(Ed25519PublicKeyFile::read)
        ?.also { log.info("ssa_tokens_on keyIds={}", it.keys) } // compare with token_signing in SSA's log
        ?: emptyMap<String, PublicKey>().also { log.warn("ssa_tokens_off: app.ssa.public-keys-path is not set") }

    private val parser = Jwts.parser()
        .keyLocator { header -> (header as? JwsHeader)?.keyId?.let(keys::get) }
        .requireIssuer("ssa")
        .build()

    /** Whether [token] claims to be one of SSA's. Says nothing about its signature. */
    fun isSsaToken(token: String): Boolean = try {
        String(Base64.getUrlDecoder().decode(token.substringBefore('.'))).contains("\"EdDSA\"")
    } catch (_: IllegalArgumentException) {
        false
    }

    fun verify(token: String): Either<ChatError, SsaIdentity> {
        // Anyone can send any text here. That is no sign of a wrong key, so it does not belong among the warnings below.
        if (!isSsaToken(token)) {
            log.debug("ssa_token_refused reason=NotFromSsa")
            return Either.Left(ChatError.InvalidToken())
        }

        val claims = try {
            parser.parseSignedClaims(token).payload
        } catch (_: ExpiredJwtException) {
            return Either.Left(ChatError.TokenExpired())
        } catch (e: Exception) {
            return refuse(e.javaClass.simpleName)
        }

        val accountId = claims.subject?.toLongOrNull()
        val username = claims["username"] as? String
        val expiresAt = claims.expiration?.toInstant()
        if (accountId == null || username.isNullOrBlank() || expiresAt == null) return refuse("MissingClaim")
        return Either.Right(SsaIdentity(accountId, username, expiresAt))
    }

    // Many of these right after a deployment mean the two servers have different keys. The token itself is not logged.
    private fun refuse(reason: String): Either<ChatError, SsaIdentity> {
        log.warn("ssa_token_refused reason={}", reason)
        return Either.Left(ChatError.InvalidToken())
    }
}
