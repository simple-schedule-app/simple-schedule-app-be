package com.geekchat.server.common.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "app")
data class AppProperties(
    val frontendUrl: String = "http://localhost:3000",
    // Additional CORS allow patterns (e.g. https://[wildcard].vercel.app for preview deploys).
    val frontendOriginPatterns: List<String> = emptyList(),
    val ssa: SsaProperties = SsaProperties(),
) {
    data class SsaProperties(
        /** PEM file with the public keys of SSA's access tokens. Blank: every token is refused. */
        val publicKeysPath: String = "",
        /** SSA's schema in the same database. Blank: another member's login id is not refused as a chat username. */
        val schema: String = "",
    ) {
        init {
            // It goes into SQL as it is.
            require(schema.isBlank() || SCHEMA_NAME.matches(schema)) { "app.ssa.schema is not a plain schema name" }
        }

        private companion object {
            val SCHEMA_NAME = Regex("[a-z_][a-z0-9_]*")
        }
    }
}
