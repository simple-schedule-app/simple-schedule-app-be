package com.geekchat.server.integration

import com.geekchat.server.auth.infrastructure.security.AccessTokenAuthenticator
import com.geekchat.server.auth.infrastructure.security.AuthenticatedUser
import com.geekchat.server.auth.infrastructure.security.JwtTokenProvider
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.application.service.AccountUserService
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.TextWebSocketHandler
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Chat with the token of an SSA login: no chat account of one's own (S3 of docs/plans/account-full-merge.md). Runs as
 * production does, on PostgreSQL, because who gets created when two first requests meet is decided by the database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class SsaTokenIntegrationTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")

        private val ssa = SsaTokens()
        private val accountIds = AtomicLong(1000)

        @DynamicPropertySource
        @JvmStatic
        fun production(registry: DynamicPropertyRegistry) {
            registry.useAsProduction(postgres)
            registry.add("SSA_PUBLIC_KEYS_PATH") { ssa.publicKeyFile().toString() }
        }

        @BeforeAll
        @JvmStatic
        fun emptySchema() {
            postgres.execute("CREATE SCHEMA geekchat")
        }
    }

    @LocalServerPort
    var port: Int = 0

    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var accountUsers: AccountUserService
    @Autowired lateinit var geekChatTokens: JwtTokenProvider
    @Autowired lateinit var authenticator: AccessTokenAuthenticator
    @Autowired lateinit var transaction: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var json: ObjectMapper

    private val http = HttpClient.newHttpClient()
    private val accountId = accountIds.incrementAndGet()
    private val username = "member_$accountId"

    private fun call(method: String, path: String, token: String, body: String? = null): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI("http://localhost:$port$path"))
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun me(token: String): JsonNode =
        call("GET", "/auth/me", token).also { assertEquals(200, it.statusCode(), it.body()) }.let { json.readTree(it.body()) }

    private fun usersOfAccount(): Int =
        jdbc.queryForObject("SELECT count(*) FROM geekchat.users WHERE account_id = ?", Int::class.java, accountId)!!

    private fun newUser(accountId: Long? = null, username: String? = null): User =
        users.save(User(id = UUID.randomUUID().toString(), nickname = "Sehui", username = username, accountId = accountId))

    // ── REST ──

    @Test
    fun `the first request of an account makes its chat user, and later ones find it`() {
        val first = me(ssa.issue(accountId, username))
        val second = me(ssa.issue(accountId, username))

        assertEquals(first.get("id").asText(), second.get("id").asText())
        assertEquals(username, first.get("nickname").asText())
        assertEquals(username, users.findByAccountId(accountId)?.username)
        assertEquals(1, usersOfAccount())
    }

    @Test
    fun `an account already linked to a chat user keeps that user`() {
        val linked = newUser(accountId, username = "old_chat_$accountId")

        assertEquals(linked.id, me(ssa.issue(accountId, username)).get("id").asText())
        assertEquals(1, usersOfAccount())
    }

    @Test
    fun `two first requests at once make one user`() {
        val (first, pending) = transaction.execute {
            val first = accountUsers.findOrCreate(accountId, username).getOrNull()!!
            first to CompletableFuture.supplyAsync { accountUsers.findOrCreate(accountId, username) }
                .also { postgres.awaitWaitingForLock() }
        }!!

        assertEquals(first.id, pending.get(30, TimeUnit.SECONDS).getOrNull()?.id)
        assertEquals(1, usersOfAccount())
    }

    @Test
    fun `a username another chat user has is left to them`() {
        val other = newUser(username = username)

        val mine = me(ssa.issue(accountId, username)).get("id").asText()

        assertNotEquals(other.id, mine)
        assertNull(users.findById(mine)?.username)
        assertEquals(username, users.findById(mine)?.nickname)
        assertEquals(other.id, users.findByUsername(username)?.id)
    }

    @Test
    fun `changing the chat username keeps the user linked to the account`() {
        val token = ssa.issue(accountId, username)
        val id = me(token).get("id").asText()

        val response = call("PATCH", "/api/users/me/username", token, """{"username":"renamed_$accountId"}""")

        assertEquals(200, response.statusCode(), response.body())
        assertEquals(id, me(token).get("id").asText())
        assertEquals("renamed_$accountId", users.findByAccountId(accountId)?.username)
    }

    @Test
    fun `a withdrawn chat user is refused and not made again`() {
        users.save(newUser(accountId).anonymize())

        assertEquals(401, call("GET", "/auth/me", ssa.issue(accountId, username)).statusCode())
        assertEquals(1, usersOfAccount())
    }

    @Test
    fun `an SSA token that is expired or signed by someone else is refused, and makes no user`() {
        val expired = ssa.issue(accountId, username, expiresAt = Instant.now().minusSeconds(1))
        val forged = ssa.issue(accountId, username, signedBy = SsaTokens().keyPair)

        assertEquals(401, call("GET", "/auth/me", expired).statusCode())
        assertEquals(401, call("GET", "/auth/me", forged).statusCode())
        assertEquals(0, usersOfAccount())
    }

    @Test
    fun `admin comes from the chat user, not from the token`() {
        val claimsAdmin = ssa.issue(accountId, username, role = "ADMIN")
        assertEquals(403, call("POST", "/api/ai/chat", claimsAdmin, """{"message":"hi"}""").statusCode())

        jdbc.update("UPDATE geekchat.users SET role = 'ADMIN' WHERE account_id = ?", accountId)

        // Not by calling the endpoint: that would go out to the AI provider.
        assertEquals("ADMIN", authenticator.authenticate(ssa.issue(accountId, username, role = "TUTOR")).getOrNull()?.role)
    }

    // A 401 would make the client log the user out over a passing failure.
    @Test
    fun `a database failure while looking up the user is a server error, not a refused token`() {
        val token = ssa.issue(accountId, username)
        postgres.execute("ALTER TABLE geekchat.users RENAME TO users_away")
        try {
            assertEquals(500, call("GET", "/auth/me", token).statusCode())
        } finally {
            postgres.execute("ALTER TABLE geekchat.users_away RENAME TO users")
        }
        assertEquals(200, call("GET", "/auth/me", token).statusCode())
    }

    // Without an expiry for the WebSocket: Android does not renew the token of a socket that was closed over it.
    @Test
    fun `GeekChat's own tokens still work, and do not limit a WebSocket`() {
        val user = newUser()
        val token = geekChatTokens.generateAccessToken(user.id, "USER")

        assertEquals(user.id, me(token).get("id").asText())
        assertEquals(Either.Right(AuthenticatedUser(user.id, "USER", expiresAt = null)), authenticator.authenticate(token))
    }

    // ── WebSocket ──

    private inner class Client(token: String) : TextWebSocketHandler() {
        val frames = LinkedBlockingQueue<JsonNode>()
        val closed = CompletableFuture<CloseStatus>()
        val session: WebSocketSession = StandardWebSocketClient()
            .execute(this, WebSocketHttpHeaders(), URI("ws://localhost:$port/ws?token=$token")).get(5, TimeUnit.SECONDS)

        override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
            frames.add(json.readTree(message.payload))
        }

        override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
            closed.complete(status)
        }

        fun assertClosedAsExpired(withinSeconds: Long) {
            val error = frames.poll(withinSeconds, TimeUnit.SECONDS)
            assertNotNull(error, "no error frame within $withinSeconds s")
            assertEquals("TOKEN_EXPIRED", error!!.get("data").get("code").asText())
            assertEquals(CloseStatus.POLICY_VIOLATION.code, closed.get(5, TimeUnit.SECONDS).code)
        }
    }

    @Test
    fun `a WebSocket opened with an SSA token is that account's user, and is closed when the token runs out`() {
        val expiresAt = Instant.now().plusSeconds(10)
        val client = Client(ssa.issue(accountId, username, expiresAt = expiresAt))
        assertEquals("connected", client.frames.poll(5, TimeUnit.SECONDS)?.get("type")?.asText())

        // Any answer to a message shows the connection was accepted: the handler refuses strangers with NOT_AUTHENTICATED.
        client.session.sendMessage(TextMessage("""{"type":"hello"}"""))
        assertEquals("UNKNOWN_EVENT", client.frames.poll(5, TimeUnit.SECONDS)?.get("data")?.get("code")?.asText())
        assertEquals(1, usersOfAccount())
        assertFalse(client.closed.isDone)

        client.assertClosedAsExpired(withinSeconds = 40)
        assertTrue(Instant.now() >= expiresAt.minusSeconds(1), "closed before the token expired")
    }

    @Test
    fun `a WebSocket with an expired SSA token is refused`() =
        Client(ssa.issue(accountId, username, expiresAt = Instant.now().minusSeconds(1))).assertClosedAsExpired(withinSeconds = 5)
}
