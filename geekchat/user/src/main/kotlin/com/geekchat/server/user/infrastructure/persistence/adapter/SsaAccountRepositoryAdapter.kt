package com.geekchat.server.user.infrastructure.persistence.adapter

import com.geekchat.server.common.config.AppProperties
import com.geekchat.server.user.domain.repository.SsaAccountRepository
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

/**
 * Reads `account` (SSA's V4__account.sql), which is in the same database under SSA's schema. Its usernames are lowercase,
 * and null once the member has withdrawn.
 *
 * SSA is another build, so nothing here notices when it renames a column. The query is therefore run once at startup, and
 * the app does not start if it fails: otherwise the rule would be off, or every change of username a server error.
 */
@Repository
class SsaAccountRepositoryAdapter(
    private val jdbc: JdbcTemplate,
    appProperties: AppProperties,
) : SsaAccountRepository {

    private val log = LoggerFactory.getLogger(javaClass)

    private val query: String? = appProperties.ssa.schema
        .takeIf { it.isNotBlank() }
        ?.let { schema -> "SELECT EXISTS (SELECT 1 FROM $schema.account WHERE username = ? AND id IS DISTINCT FROM CAST(? AS bigint))" }

    init {
        if (query == null) {
            log.warn("ssa_login_id_check_off: app.ssa.schema is not set")
        } else {
            isLoginIdOfAnotherAccount(username = "", accountId = null)
            log.info("ssa_login_id_check_on schema={}", appProperties.ssa.schema)
        }
    }

    override fun isLoginIdOfAnotherAccount(username: String, accountId: Long?): Boolean =
        query != null && jdbc.queryForObject(query, Boolean::class.java, username, accountId) == true
}
