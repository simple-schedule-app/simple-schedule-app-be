package com.geekchat.server.integration

import com.geekchat.server.auth.infrastructure.security.JwtTokenProvider
import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.application.service.UserService
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Members change their chat name and chat username (docs/plans/chat-profile-name.md). Runs as production does: on
 * PostgreSQL, with SSA's accounts in the schema next to it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ChatProfileIntegrationTest {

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
            registry.add("SSA_DB_SCHEMA") { "ssa" }
        }

        // The columns chat reads, as SSA's V4__account.sql has them.
        @BeforeAll
        @JvmStatic
        fun schemas() = postgres.execute(
            "CREATE SCHEMA geekchat",
            "CREATE SCHEMA ssa",
            "CREATE TABLE ssa.account (id bigint PRIMARY KEY, username varchar(20) UNIQUE)",
        ).let {}
    }

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var messages: MessageService
    @Autowired lateinit var geekChatTokens: JwtTokenProvider
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transaction: TransactionTemplate

    /** A member of SSA, signed up there with [loginId]. Uses chat only once [token] is sent. */
    private inner class Member(val loginId: String) {
        val accountId = accountIds.incrementAndGet()
        val token = ssa.issue(accountId, loginId)
        val chatUser: User get() = users.findByAccountId(accountId)!!

        init {
            jdbc.update("INSERT INTO ssa.account (id, username) VALUES (?, ?)", accountId, loginId)
        }
    }

    private fun member(): Member = Member("m_${UUID.randomUUID().toString().take(8)}")

    private fun patch(token: String?, field: String, body: String): MockHttpServletResponse =
        mockMvc.patch("/api/users/me/$field") {
            token?.let { header("Authorization", "Bearer $it") }
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andReturn().response

    private fun setName(token: String?, nickname: String) = patch(token, "nickname", json.writeValueAsString(mapOf("nickname" to nickname)))
    private fun setUsername(token: String?, username: String) = patch(token, "username", """{"username":"$username"}""")

    private fun get(token: String, path: String): JsonNode =
        json.readTree(mockMvc.get(path) { header("Authorization", "Bearer $token") }.andReturn().response.getContentAsString(Charsets.UTF_8))

    private fun MockHttpServletResponse.json(): JsonNode = json.readTree(getContentAsString(Charsets.UTF_8))

    // ── Name ──

    @Test
    fun `a new name is stored, returned as stored, and seen by the others at their next request`() {
        val me = member()
        val peer = member()
        val myId = get(me.token, "/auth/me").get("id").asText()
        val roomId = json.readTree(
            mockMvc.post("/api/rooms") {
                header("Authorization", "Bearer ${peer.token}")
                contentType = MediaType.APPLICATION_JSON
                content = """{"memberIds":["$myId"]}"""
            }.andReturn().response.contentAsString,
        ).get("id").asText()
        messages.sendMessage(roomId, myId, "sent under the old name", UUID.randomUUID().toString())
        val name = "정다은 ${me.accountId}"

        val response = setName(me.token, "  $name ")

        assertEquals(200, response.status)
        assertEquals(json.readTree("""{"nickname":"$name"}"""), response.json())
        assertEquals(name, get(me.token, "/auth/me").get("nickname").asText())
        val room = get(peer.token, "/api/rooms").first { it.get("id").asText() == roomId }
        assertEquals(name, room.get("members").first { it.get("userId").asText() == myId }.get("nickname").asText())
        assertEquals(name, get(peer.token, "/api/rooms/$roomId/messages").findValue("senderNickname").asText())
        assertEquals(myId, get(peer.token, "/api/users/search?q=$name").single().get("id").asText())
    }

    @Test
    fun `a new name leaves the username alone, and the other way round`() {
        val me = member()

        assertEquals(200, setName(me.token, "정다은").status)
        assertEquals(me.loginId, me.chatUser.username)

        assertEquals(200, setUsername(me.token, "renamed_${me.accountId}").status)
        assertEquals("정다은", me.chatUser.nickname)
    }

    @Test
    fun `two members may have the same name`() {
        val name = "동명이인"

        assertEquals(200, setName(member().token, name).status)
        assertEquals(200, setName(member().token, name).status)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"nickname":"   "}""",
            """{"nickname":"aaaaaaaaaaaaaaaaaaaaa"}""",
            """{"nickname":"\u200b"}""",
            """{"nickname":"line\nbreak"}""",
            """{"nickname":"half \ud83d"}""",
            """{"nickname":"deleted_user_1a2b3c4"}""",
            """{"nickname":null}""",
            "{}",
            "{",
        ],
    )
    fun `a name that is not allowed is a 400 in the usual shape, and changes nothing`(body: String) {
        val me = member()
        get(me.token, "/auth/me")

        val response = patch(me.token, "nickname", body)

        assertEquals(400, response.status, response.contentAsString)
        assertEquals(setOf("statusCode", "message", "error"), response.json().propertyNames().toSet())
        assertEquals(me.loginId, me.chatUser.nickname)
    }

    @Test
    fun `the name one already has is accepted and not written again`() {
        val me = member()
        setName(me.token, "정다은")
        val before = me.chatUser

        assertEquals(200, setName(me.token, " 정다은 ").status)

        assertEquals(before, me.chatUser)
    }

    @Test
    fun `without a token it is a 401`() = assertEquals(401, setName(null, "정다은").status)

    @Test
    fun `a username changed meanwhile is kept, and a user who withdrew meanwhile stays withdrawn`() {
        fun setNameDuring(update: String): Pair<Either<ChatError, User>, User> {
            val me = member()
            val id = get(me.token, "/auth/me").get("id").asText()
            val result = transaction.execute {
                jdbc.update("UPDATE geekchat.users SET $update WHERE id = ?", id)
                CompletableFuture.supplyAsync { userService.setNickname(id, "정다은") }.also { postgres.awaitWaitingForLock() }
            }!!.get(30, TimeUnit.SECONDS)
            return result to me.chatUser
        }

        val (renamed, stored) = setNameDuring("username = 'changed_meanwhile'")
        assertEquals("정다은", renamed.getOrNull()?.nickname)
        assertEquals("정다은" to "changed_meanwhile", stored.nickname to stored.username)

        val (refused, withdrawn) = setNameDuring("status = 'WITHDRAWN', username = NULL, nickname = 'deleted_user_1a2b3c4'")
        assertEquals(Either.Left(ChatError.AccountWithdrawn()), refused)
        assertEquals("deleted_user_1a2b3c4", withdrawn.nickname)
    }

    // ── Username ──

    @ParameterizedTest
    @ValueSource(strings = ["ab", "Upper", "has space", " trimmed", "aaaaaaaaaaaaaaaaaaaaa", ""])
    fun `a username of the wrong form is a 400, and is not made to fit`(username: String) {
        val me = member()

        assertEquals(400, setUsername(me.token, username).status)
        assertEquals(me.loginId, me.chatUser.username)
    }

    // ── Username: another member's login id ──

    @Test
    fun `another member's login id is refused like a username in use, also before they have used chat`() {
        val me = member()
        val neverInChat = member()
        val inChat = member().also { get(it.token, "/auth/me") }

        val refused = setUsername(me.token, neverInChat.loginId)
        val taken = setUsername(me.token, inChat.loginId)

        assertEquals(409, refused.status, refused.contentAsString)
        assertEquals(409, taken.status)
        assertEquals(taken.contentAsString.replace(inChat.loginId, "X"), refused.contentAsString.replace(neverInChat.loginId, "X"))
        assertEquals(me.loginId, me.chatUser.username)
    }

    @Test
    fun `one can go back to one's own login id`() {
        val me = member()
        assertEquals(200, setUsername(me.token, "away_${me.accountId}").status)

        assertEquals(200, setUsername(me.token, me.loginId).status)

        assertEquals(me.loginId, me.chatUser.username)
    }

    @Test
    fun `a chat user without an SSA account cannot take any login id`() {
        val loginId = member().loginId
        val user = users.save(User(id = UUID.randomUUID().toString(), nickname = "Unlinked"))

        assertEquals(409, setUsername(geekChatTokens.generateAccessToken(user.id, "USER"), loginId).status)
        assertEquals(200, setUsername(geekChatTokens.generateAccessToken(user.id, "USER"), "free_${loginId}").status)
    }

    // The rule is about changing: a username that got there earlier is left alone (docs/plans/chat-profile-name.md 8).
    @Test
    fun `a username that is already someone's login id stays until it is changed`() {
        val holder = member()
        get(holder.token, "/auth/me")
        val late = member()
        users.save(holder.chatUser.withUsername(late.loginId))

        assertEquals(200, setUsername(holder.token, late.loginId).status)
        assertEquals(200, setName(holder.token, "정다은").status)
        assertEquals(late.loginId, holder.chatUser.username)
    }
}
