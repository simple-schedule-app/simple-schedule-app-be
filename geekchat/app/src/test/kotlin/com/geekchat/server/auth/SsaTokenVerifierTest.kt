package com.geekchat.server.auth

import com.geekchat.server.auth.infrastructure.security.SsaIdentity
import com.geekchat.server.auth.infrastructure.security.SsaTokenVerifier
import com.geekchat.server.common.config.AppProperties
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.integration.SsaTokens
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64

class SsaTokenVerifierTest {

    private val ssa = SsaTokens()
    private val verifier = verifierWith(ssa.publicKeyFile().toString())

    private fun verifierWith(path: String) = SsaTokenVerifier(
        AppProperties(
            jwt = AppProperties.JwtProperties(secret = "test-only-secret-with-at-least-32-characters"),
            ssa = AppProperties.SsaProperties(publicKeysPath = path),
        ),
    )

    private fun assertInvalid(token: String, by: SsaTokenVerifier = verifier) =
        assertEquals(Either.Left(ChatError.InvalidToken()), by.verify(token))

    @Test
    fun `an SSA token tells whose account it is for and until when`() {
        val expiresAt = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS)
        val token = ssa.issue(42, "jungsehui", expiresAt = expiresAt)

        assertTrue(verifier.isSsaToken(token))
        assertEquals(Either.Right(SsaIdentity(42, "jungsehui", expiresAt)), verifier.verify(token))
    }

    @Test
    fun `an expired token is told apart from an invalid one`() {
        val token = ssa.issue(42, "jungsehui", expiresAt = Instant.now().minusSeconds(1))

        assertEquals(Either.Left(ChatError.TokenExpired()), verifier.verify(token))
    }

    @Test
    fun `a token signed with another key is refused, whatever key id it names`() {
        val other = SsaTokens()

        assertInvalid(ssa.issue(42, "jungsehui", signedBy = other.keyPair))
        assertInvalid(other.issue(42, "jungsehui"))
        assertInvalid(ssa.issue(42, "jungsehui", keyId = null))
    }

    @Test
    fun `a token from another issuer is refused`() = assertInvalid(ssa.issue(42, "jungsehui", issuer = "someone-else"))

    @Test
    fun `a token without an account id or a username is refused`() {
        assertInvalid(ssa.issue(42, "jungsehui", subject = null))
        assertInvalid(ssa.issue(42, "jungsehui", subject = "0b7df353-882e-4150-9641-529b5c664e75"))
        assertInvalid(ssa.issue(42, null))
        assertInvalid(ssa.issue(42, " "))
    }

    @Test
    fun `a token without an expiry is refused`() {
        val token = Jwts.builder().header().keyId(SsaTokens.keyId(ssa.keyPair.public)).and()
            .issuer("ssa").subject("42").claim("username", "jungsehui")
            .signWith(ssa.keyPair.private, Jwts.SIG.EdDSA).compact()

        assertInvalid(token)
    }

    // The public key is no secret: a server that took it as an HMAC secret would accept anyone's token.
    @Test
    fun `a token signed with the public key as an HMAC secret is refused`() {
        val token = Jwts.builder().header().keyId(SsaTokens.keyId(ssa.keyPair.public)).and()
            .issuer("ssa").subject("42").claim("username", "jungsehui")
            .signWith(Keys.hmacShaKeyFor(ssa.keyPair.public.encoded)).compact()

        assertFalse(verifier.isSsaToken(token))
        assertInvalid(token)
    }

    @Test
    fun `both keys work while SSA replaces its key`() {
        val next = SsaTokens()
        val both = verifierWith(ssa.publicKeyFile(next.keyPair.public).toString())

        assertTrue(both.verify(ssa.issue(1, "jungsehui")).isRight)
        assertTrue(both.verify(next.issue(1, "jungsehui")).isRight)
    }

    @Test
    fun `without a key file SSA tokens are refused`() = assertInvalid(ssa.issue(42, "jungsehui"), by = verifierWith(""))

    @Test
    fun `text that is not a token is not taken for one of SSA's`() {
        assertFalse(verifier.isSsaToken("not a token"))
        assertFalse(verifier.isSsaToken(""))
        assertInvalid("not a token")
    }

    @Test
    fun `a key file that cannot be used stops the app from starting`(@TempDir dir: Path) {
        val rsa = KeyPairGenerator.getInstance("RSA").generateKeyPair().public
        val unusable = listOf(
            dir.resolve("absent.pem"),
            dir, // what Docker makes when the file to mount is not there
            Files.writeString(dir.resolve("empty.pem"), ""),
            Files.writeString(dir.resolve("rsa.pem"), SsaTokens.pem(rsa)),
            Files.writeString(dir.resolve("broken.pem"), "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----\n"),
            Files.writeString(
                dir.resolve("private.pem"),
                "-----BEGIN PRIVATE KEY-----\n${Base64.getEncoder().encodeToString(ssa.keyPair.private.encoded)}\n-----END PRIVATE KEY-----\n",
            ),
        )

        unusable.forEach { path ->
            val error = assertThrows(IllegalStateException::class.java, { verifierWith(path.toString()) }, path.toString())
            assertTrue(error.message!!.contains(path.toString()), error.message)
        }
    }
}
