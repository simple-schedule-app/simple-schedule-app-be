package com.geekchat.server.integration

import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.chat.domain.event.MessageRead
import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.room.application.service.ChatRoomService
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.infrastructure.scheduler.RoomExpirationScheduler
import com.geekchat.server.support.chatTokenFor
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * A member's read position (`chat_room_member.last_read_at`): what the room list shows, and that writers of the same
 * row at the same time neither move it back nor undo one another.
 *
 * Runs on PostgreSQL as production does: row locks and the rounding of timestamps are what is tested.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@Testcontainers
class ReadPositionIntegrationTest {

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

    @Autowired lateinit var messageService: MessageService
    @Autowired lateinit var chatRoomService: ChatRoomService
    @Autowired lateinit var expiration: RoomExpirationScheduler
    @Autowired lateinit var rooms: ChatRoomRepository
    @Autowired lateinit var members: ChatRoomMemberRepository
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transaction: TransactionTemplate
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var objectMapper: ObjectMapper
    @Autowired lateinit var events: ApplicationEvents

    private val me by lazy { newUser() }
    private val myToken by lazy { jdbc.chatTokenFor(me) }
    private val peer by lazy { newUser() }

    private fun newUser(): String = users.save(User(id = UUID.randomUUID().toString(), nickname = "Reader")).id

    private fun room(expiresAt: Instant? = null): String {
        val room = rooms.save(ChatRoom(id = UUID.randomUUID().toString(), type = ChatRoomType.GROUP, name = "Read", expiresAt = expiresAt))
        listOf(me, peer).forEach {
            members.save(ChatRoomMember(id = UUID.randomUUID().toString(), userId = it, chatRoomId = room.id))
        }
        return room.id
    }

    private fun send(roomId: String, sender: String): Message =
        messageService.sendMessage(roomId, sender, "hi", UUID.randomUUID().toString()).getOrNull()!!

    private fun member(roomId: String, userId: String = me): ChatRoomMember = members.findByUserIdAndChatRoomId(userId, roomId)!!

    /** [message]'s time as the database keeps it (microseconds). */
    private fun storedTime(message: Message): Instant = Instant.parse(
        postgres.createConnection("").use { connection ->
            connection.prepareStatement("SELECT to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') FROM geekchat.message WHERE id = ?")
                .apply { setString(1, message.id) }
                .executeQuery().apply { next() }.getString(1)
        },
    )

    private fun roomInMyList(roomId: String): JsonNode {
        val body = mockMvc.get("/api/rooms") { header("Authorization", "Bearer $myToken") }
            .andExpect { status { isOk() } }
            .andReturn().response.contentAsString
        return objectMapper.readTree(body).first { it.get("id").asText() == roomId }
    }

    /** Runs [work] on another thread, so in its own transaction, and waits for it. */
    private fun <T> elsewhere(work: () -> T): T = CompletableFuture.supplyAsync(work).get(30, TimeUnit.SECONDS)

    // ────── The room list ──────

    @Test
    fun `a room I never read has a null lastReadAt, whatever the others read`() {
        val roomId = room()
        send(roomId, peer)

        val listed = roomInMyList(roomId)

        assertTrue(listed.has("lastReadAt"), "$listed")
        assertTrue(listed.get("lastReadAt").isNull, "$listed")
        assertFalse(listed.get("lastMessageAt").isNull, "$listed")
    }

    @Test
    fun `when the last message is mine, lastReadAt equals lastMessageAt`() {
        val roomId = room()
        send(roomId, peer)
        send(roomId, me)

        val listed = roomInMyList(roomId)

        assertFalse(listed.get("lastReadAt").isNull, "$listed")
        assertEquals(listed.get("lastMessageAt"), listed.get("lastReadAt"))
    }

    // Clocks on Linux give nanoseconds and the columns keep microseconds; both columns must round the same way.
    @Test
    fun `the two times stay equal when they are rounded`() {
        val roomId = room()
        val at = Instant.parse("2030-01-01T00:00:00.123456789Z")

        rooms.save(rooms.findById(roomId)!!.withLastMessageAt(at))
        assertTrue(members.advanceLastReadAt(me, roomId, at))

        assertEquals(rooms.findById(roomId)!!.lastMessageAt, member(roomId).lastReadAt)
    }

    @Test
    fun `after a newer message from someone else, lastReadAt stays at mine until I read it`() {
        val roomId = room()
        val mine = send(roomId, me)
        val theirs = send(roomId, peer)

        assertEquals(storedTime(mine), Instant.parse(roomInMyList(roomId).get("lastReadAt").asText()))

        messageService.markAsRead(roomId, me, theirs.id)

        assertEquals(storedTime(theirs), Instant.parse(roomInMyList(roomId).get("lastReadAt").asText()))
    }

    // ────── Writers of the same row at the same time ──────

    @Test
    fun `the position moves only forward and says whether it moved`() {
        val roomId = room()
        val at = Instant.parse("2030-01-01T00:00:00Z")

        assertTrue(members.advanceLastReadAt(me, roomId, at))
        assertFalse(members.advanceLastReadAt(me, roomId, at))
        assertFalse(members.advanceLastReadAt(me, roomId, at.minusSeconds(1)))
        assertEquals(at, member(roomId).lastReadAt)

        assertTrue(members.advanceLastReadAt(me, roomId, at.plusSeconds(1)))
        assertEquals(at.plusSeconds(1), member(roomId).lastReadAt)
        assertEquals(null, member(roomId, peer).lastReadAt)
    }

    @Test
    fun `reading an older message does not undo a newer read that finished meanwhile`() {
        val roomId = room()
        val older = send(roomId, peer)
        val newer = send(roomId, peer)

        transaction.executeWithoutResult {
            assertEquals(null, member(roomId).lastReadAt) // what this transaction goes on believing
            elsewhere { messageService.markAsRead(roomId, me, newer.id) }

            assertTrue(messageService.markAsRead(roomId, me, older.id).isRight)
        }

        assertEquals(storedTime(newer), member(roomId).lastReadAt)

        val newest = send(roomId, peer)
        messageService.markAsRead(roomId, me, newest.id)
        val announced = events.stream(MessageRead::class.java).filter { it.roomId == roomId }.map { it.lastReadAt }.toList()
        assertTrue(storedTime(newest) in announced, "a read that moved the position is announced: $announced")
        assertFalse(storedTime(older) in announced, "the older read did not move the position: $announced")
    }

    @Test
    fun `muting a room does not undo a read that finished meanwhile`() {
        val roomId = room()
        val message = send(roomId, peer)

        transaction.executeWithoutResult {
            assertEquals(null, member(roomId).lastReadAt)
            elsewhere { messageService.markAsRead(roomId, me, message.id) }

            assertTrue(chatRoomService.setRoomMuted(me, roomId, true).isRight)
        }

        assertTrue(member(roomId).muted)
        assertEquals(storedTime(message), member(roomId).lastReadAt)
    }

    @Test
    fun `reading does not undo a mute that finished meanwhile`() {
        val roomId = room()
        val message = send(roomId, peer)

        transaction.executeWithoutResult {
            assertFalse(member(roomId).muted)
            elsewhere { chatRoomService.setRoomMuted(me, roomId, true) }

            assertTrue(messageService.markAsRead(roomId, me, message.id).isRight)
        }

        assertTrue(member(roomId).muted)
        assertNotNull(member(roomId).lastReadAt)
    }

    // Sending and expiry both write the room's row and then its members' rows. In the opposite order one of them would
    // hold what the other waits for, and PostgreSQL would end it with a deadlock error. Each test below holds one side
    // between its two writes, so the other side shows its order.

    @Test
    fun `sending to a room that is just expiring does not deadlock`() {
        val roomId = room(expiresAt = Instant.now().minus(1, ChronoUnit.HOURS))

        val sending = transaction.execute {
            expiration.processExpiringRooms() // the room is written, the members only at the commit
            CompletableFuture.supplyAsync { messageService.sendMessage(roomId, me, "hi", UUID.randomUUID().toString()) }
                .also { awaitWaitingForLock() }
        }!!

        assertTrue(sending.get(30, TimeUnit.SECONDS).isLeft, "the room expired first")
        assertEquals(emptyList<ChatRoomMember>(), members.findAllByChatRoomId(roomId))
    }

    @Test
    fun `a room expiring just as someone sends to it does not deadlock`() {
        val roomId = room(expiresAt = Instant.now().minus(1, ChronoUnit.HOURS))

        // What sendMessage writes, in its order.
        val expiring = transaction.execute {
            assertTrue(rooms.recordMessageAt(roomId, Instant.now()))
            CompletableFuture.runAsync { expiration.processExpiringRooms() }.also {
                awaitWaitingForLock()
                assertTrue(members.advanceLastReadAt(me, roomId, Instant.now()))
            }
        }!!

        expiring.get(30, TimeUnit.SECONDS)
        assertEquals(emptyList<ChatRoomMember>(), members.findAllByChatRoomId(roomId))
    }

    /** Waits until a session of the app is stopped at a row lock. */
    private fun awaitWaitingForLock() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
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
