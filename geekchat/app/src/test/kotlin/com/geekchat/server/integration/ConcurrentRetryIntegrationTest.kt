package com.geekchat.server.integration

import com.geekchat.server.auth.infrastructure.security.JwtTokenProvider
import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.chat.domain.model.MessageType
import com.geekchat.server.chat.domain.repository.MessageRepository
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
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
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.reflect.full.memberProperties

/**
 * A client that lost its connection sends the message again on the next one, and the first send may still be going on.
 * The second must be answered like any other retry: the stored message, once. Runs on PostgreSQL as production does,
 * where a statement that fails takes its whole transaction with it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ConcurrentRetryIntegrationTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")

        @DynamicPropertySource
        @JvmStatic
        fun production(registry: DynamicPropertyRegistry) = registry.useAsProduction(postgres)

        @BeforeAll
        @JvmStatic
        fun emptySchema() {
            postgres.execute("CREATE SCHEMA geekchat")
        }
    }

    @LocalServerPort
    var port: Int = 0

    @Autowired lateinit var messageService: MessageService
    @Autowired lateinit var messages: MessageRepository
    @Autowired lateinit var rooms: ChatRoomRepository
    @Autowired lateinit var members: ChatRoomMemberRepository
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var tokens: JwtTokenProvider
    @Autowired lateinit var transaction: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcTemplate

    private val me by lazy { newUser() }
    private val peer by lazy { newUser() }
    private val clientMessageId = UUID.randomUUID().toString()

    private fun newUser(): String = users.save(User(id = UUID.randomUUID().toString(), nickname = "Sender")).id

    private fun room(): String {
        val room = rooms.save(ChatRoom(id = UUID.randomUUID().toString(), type = ChatRoomType.GROUP, name = "Retry"))
        listOf(me, peer).forEach {
            members.save(ChatRoomMember(id = UUID.randomUUID().toString(), userId = it, chatRoomId = room.id))
        }
        return room.id
    }

    private fun send(roomId: String, sender: String = me): Either<ChatError, Message> =
        messageService.sendMessage(roomId, sender, "hi", clientMessageId)

    private fun stored(): Int =
        jdbc.queryForObject("SELECT count(*) FROM geekchat.message WHERE client_message_id = ?", Int::class.java, clientMessageId)!!

    /** Runs [second] while the first send is stored but not committed, and lets the first commit once [second] waits for it. */
    private fun <T> whileFirstSendIsGoingOn(roomId: String, second: () -> T): Pair<Message, T> {
        val (first, pending) = transaction.execute {
            val first = send(roomId).getOrNull()!!
            first to CompletableFuture.supplyAsync(second).also { awaitWaitingForLock() }
        }!!
        return first to pending.get(30, TimeUnit.SECONDS)
    }

    @Test
    fun `a retry during the first send gets the first send's message`() {
        val roomId = room()

        val (first, retry) = whileFirstSendIsGoingOn(roomId) { send(roomId) }

        assertEquals(first.id, retry.getOrNull()?.id)
        assertEquals(1, stored())
    }

    @Test
    fun `a retry is stored itself if the first send is undone`() {
        val roomId = room()

        val (first, pending) = transaction.execute { status ->
            val first = send(roomId).getOrNull()!!
            val pending = CompletableFuture.supplyAsync { send(roomId) }.also { awaitWaitingForLock() }
            status.setRollbackOnly()
            first to pending
        }!!
        val retry = pending.get(30, TimeUnit.SECONDS).getOrNull()!!

        assertNotEquals(first.id, retry.id)
        assertEquals(retry, messages.findByClientMessageId(clientMessageId))
    }

    // The message is hidden with its room, but its clientMessageId is still taken.
    @Test
    fun `the clientMessageId of an expired room's message is refused as taken`() {
        val expired = room()
        send(expired)
        transaction.executeWithoutResult { messages.softDeleteByRoomId(expired, Instant.now()) }

        assertEquals(Either.Left(ChatError.MessageNotFound(clientMessageId)), send(room()))
    }

    @Test
    fun `someone else using the same clientMessageId at that moment does not get the message`() {
        val roomId = room()

        val (_, other) = whileFirstSendIsGoingOn(roomId) { send(roomId, sender = peer) }

        assertEquals(Either.Left(ChatError.MessageNotFound(clientMessageId)), other)
        assertEquals(1, stored())
    }

    @Test
    fun `the retry is acknowledged and its connection stays open`() {
        val roomId = room()
        val frames = LinkedBlockingQueue<String>()
        val closed = CompletableFuture<CloseStatus>()
        val handler = object : TextWebSocketHandler() {
            override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
                frames += message.payload
            }

            override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
                closed.complete(status)
            }
        }
        val client = StandardWebSocketClient()
            .execute(handler, WebSocketHttpHeaders(), URI("ws://localhost:$port/ws?token=${tokens.generateAccessToken(me, "USER")}"))
            .get(5, TimeUnit.SECONDS)

        val (first, _) = whileFirstSendIsGoingOn(roomId) {
            client.sendMessage(TextMessage("""{"type":"send_message","data":{"roomId":"$roomId","clientMessageId":"$clientMessageId","content":"hi"}}"""))
        }

        val ack = generateSequence { frames.poll(5, TimeUnit.SECONDS) }.firstOrNull { it.contains("message_ack") }
        assertTrue(ack?.contains(first.id) == true, "ack=$ack closed=${closed.getNow(null)}")
        assertTrue(client.isOpen)
        client.close()
    }

    // The INSERT names its columns itself, so one that is forgotten there would be lost without an error.
    @Test
    fun `every field of a message is stored as given, set or not`() {
        val roomId = room()
        val plain = Message(id = UUID.randomUUID().toString(), chatRoomId = roomId, senderId = me, clientMessageId = "plain-$clientMessageId", content = "가 😀")
        val full = plain.copy(
            id = UUID.randomUUID().toString(), clientMessageId = "full-$clientMessageId", type = MessageType.entries.last { it != plain.type },
            expiresAt = Instant.parse("2030-01-01T00:00:00.123456Z"), replyToMessageId = plain.id, burnAfterRead = true,
        )

        // A new field belongs in `full` with another value than its default, or it is not tested here.
        val same = Message::class.memberProperties.filter { it.get(plain) == it.get(full) }.map { it.name }.toSet()
        assertEquals(setOf("chatRoomId", "senderId", "content", "createdAt", "updatedAt", "deletedAt"), same)

        for (message in listOf(plain, full)) {
            val saved = transaction.execute { messages.save(message) }!!

            assertEquals(message.copy(createdAt = saved.createdAt, updatedAt = saved.updatedAt), saved)
            assertEquals(saved, messages.findById(message.id))
        }
    }

    /** Waits until a session of the app is stopped at a row lock. */
    private fun awaitWaitingForLock() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        // Its own connection: inside a transaction PostgreSQL keeps showing the sessions of the first look.
        postgres.createConnection("").use { connection ->
            while (true) {
                val waiting = connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'").apply { next() }.getInt(1)
                }
                if (waiting > 0) return
                check(System.nanoTime() < deadline) { "no session is waiting for a lock" }
                Thread.sleep(20)
            }
        }
    }
}
