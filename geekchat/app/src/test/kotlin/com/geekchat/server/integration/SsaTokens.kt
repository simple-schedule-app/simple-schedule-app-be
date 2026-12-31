package com.geekchat.server.integration

import io.jsonwebtoken.Jwts
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date

/**
 * Access tokens as SSA's `TokenService` issues them, signed with a key made for the test run. The names are written out
 * and not shared with the code that reads them: they are the contract between the two servers.
 */
class SsaTokens {

    val keyPair: KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    /** A file as SSA_PUBLIC_KEYS_PATH names it. */
    fun publicKeyFile(vararg others: PublicKey): Path =
        Files.createTempFile("ssa-public", ".pem").also { file ->
            Files.writeString(file, (others.toList() + keyPair.public).joinToString("") { pem(it) })
            file.toFile().deleteOnExit()
        }

    fun issue(
        accountId: Long,
        username: String?,
        role: String = "STUDENT",
        expiresAt: Instant = Instant.now() + Duration.ofHours(24),
        issuer: String = "ssa",
        subject: String? = accountId.toString(),
        signedBy: KeyPair = keyPair,
        keyId: String? = keyId(keyPair.public),
    ): String = Jwts.builder()
        .header().keyId(keyId).and()
        .issuer(issuer)
        .subject(subject)
        .claim("memberId", accountId)
        .claim("role", role)
        .claim("username", username)
        .issuedAt(Date())
        .expiration(Date.from(expiresAt))
        .signWith(signedBy.private, Jwts.SIG.EdDSA)
        .compact()

    companion object {
        fun keyId(key: PublicKey): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key.encoded))

        fun pem(key: PublicKey): String =
            "-----BEGIN PUBLIC KEY-----\n${Base64.getMimeEncoder().encodeToString(key.encoded)}\n-----END PUBLIC KEY-----\n"
    }
}
