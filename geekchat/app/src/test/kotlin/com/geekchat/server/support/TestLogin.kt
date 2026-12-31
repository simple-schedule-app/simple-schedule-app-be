package com.geekchat.server.support

import com.geekchat.server.auth.domain.model.RefreshToken
import com.geekchat.server.auth.domain.repository.RefreshTokenRepository
import com.geekchat.server.integration.SsaTokens
import com.geekchat.server.user.application.service.AccountUserService
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Profile
import org.springframework.core.env.MapPropertySource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Plays SSA in the tests: signs access tokens with a key made for this run. The chat server itself cannot make any. */
object TestSsa {
    val tokens = SsaTokens()
    val publicKeyFile: String by lazy { tokens.publicKeyFile().toString() }

    private val accountIds = AtomicLong(900_000)

    fun newAccountId(): Long = accountIds.incrementAndGet()
}

/** Lets every context accept [TestSsa]'s tokens (META-INF/spring.factories). A test that names its own key file wins. */
class TestSsaKeys : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        context.environment.propertySources.addLast(
            MapPropertySource("testSsaKeys", mapOf("SSA_PUBLIC_KEYS_PATH" to TestSsa.publicKeyFile)),
        )
    }
}

/**
 * `GET /auth/dev-login?name=X`: a token for a chat user of that name, the same user each time. The server has no such
 * path. It is here so that tests about rooms and messages need not know how one logs in.
 */
@Profile("dev")
@RestController
class TestLoginController(
    private val accountUsers: AccountUserService,
    private val jdbc: JdbcTemplate,
    private val refreshTokens: RefreshTokenRepository,
) {
    private val accountIds = ConcurrentHashMap<String, Long>()

    @GetMapping("/auth/dev-login")
    fun login(@RequestParam name: String, @RequestParam(defaultValue = "false") admin: Boolean): Map<String, String> {
        val accountId = accountIds.computeIfAbsent(name) { TestSsa.newAccountId() }
        val user = accountUsers.findOrCreate(accountId, name).getOrNull()!!
        if (admin) jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", user.id)
        return mapOf(
            "accessToken" to TestSsa.tokens.issue(accountId, name),
            "refreshToken" to refreshTokenOf(user.id),
            "message" to "Logged in as $name",
        )
    }

    // For AuthIntegrationTest, as long as /auth/refresh and /auth/logout exist (docs/plans/account-full-merge.md 10.2).
    // Lives as long as a real one. An hour is not enough: off UTC, H2 gives times back shifted by the zone's offset.
    private fun refreshTokenOf(userId: String): String = refreshTokens.save(
        RefreshToken(UUID.randomUUID().toString(), userId, UUID.randomUUID().toString(), Instant.now().plus(14, ChronoUnit.DAYS)),
    ).token
}

/** A token for a chat user that a test stored without an SSA account: links it to a new one. */
fun JdbcTemplate.chatTokenFor(userId: String): String {
    val accountId = TestSsa.newAccountId()
    check(update("UPDATE users SET account_id = ? WHERE id = ? AND account_id IS NULL", accountId, userId) == 1) {
        "no chat user $userId without an account"
    }
    return TestSsa.tokens.issue(accountId, "linked_$accountId")
}
