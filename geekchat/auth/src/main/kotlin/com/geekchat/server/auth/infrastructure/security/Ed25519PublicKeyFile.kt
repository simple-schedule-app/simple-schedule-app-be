package com.geekchat.server.auth.infrastructure.security

import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Reads the public keys SSA signs with: a PEM file with one or more `PUBLIC KEY` blocks (two while a key is being
 * replaced). A file that cannot be used stops the app from starting.
 */
internal object Ed25519PublicKeyFile {

    private val BLOCK = Regex("-----BEGIN PUBLIC KEY-----(.*?)-----END PUBLIC KEY-----", RegexOption.DOT_MATCHES_ALL)

    /** The keys by id. */
    fun read(path: String): Map<String, PublicKey> {
        val pem = try {
            Files.readString(Path.of(path))
        } catch (e: java.io.IOException) {
            throw IllegalStateException("Cannot read the SSA public key file: $path", e)
        }
        val keys = BLOCK.findAll(pem).map { parse(it.groupValues[1], path) }.associateBy(::keyId)
        check(keys.isNotEmpty()) { "The SSA public key file has no PUBLIC KEY block: $path" }
        return keys
    }

    /** The token header's `kid`: SHA-256 of the key's DER form. SSA computes the same, so there is no id to configure. */
    fun keyId(key: PublicKey): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key.encoded))

    private fun parse(base64: String, path: String): PublicKey = try {
        KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(Base64.getMimeDecoder().decode(base64)))
    } catch (e: GeneralSecurityException) {
        throw IllegalStateException("Not an Ed25519 public key: $path", e)
    } catch (e: IllegalArgumentException) {
        throw IllegalStateException("Not a PEM file: $path", e)
    }
}
