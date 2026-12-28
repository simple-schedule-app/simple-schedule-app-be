package com.geekchat.server.integration

import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.infrastructure.scheduler.RoomExpirationScheduler
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * What sending a message writes to the room's row (`chat_room.last_message_at`) while others write the same row: another
 * message, or the room's expiry. Runs on PostgreSQL as production does, since row locks are what is tested.
 */
@SpringBootTest
@Testcontainers
class LastMessageAtIntegrationTest {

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
    @Autowired lateinit var expiration: RoomExpirationScheduler
    @Autowired lateinit var rooms: ChatRoomRepository
    @Autowired lateinit var members: ChatRoomMemberRepository
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var transaction: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcTemplate

    private val me by lazy { users.save(User(id = UUID.randomUUID().toString(), nickname = "Sender")).id }

    private fun room(expiresAt: Instant? = null): String {
        val room = rooms.save(ChatRoom(id = UUID.randomUUID().toString(), type = ChatRoomType.GROUP, name = "Last", expiresAt = expiresAt))
        members.save(ChatRoomMember(id = UUID.randomUUID().toString(), userId = me, chatRoomId = room.id))
        return room.id
    }

    private fun send(roomId: String): Either<ChatError, Message> =
        messageService.sendMessage(roomId, me, "hi", UUID.randomUUID().toString())

    private fun count(sql: String, roomId: String): Int = jdbc.queryForObject(sql, Int::class.java, roomId)!!

    @Test
    fun `sending moves lastMessageAt to the message's time`() {
        val roomId = room()

        val message = send(roomId).getOrNull()!!

        assertEquals(1, count("SELECT count(*) FROM geekchat.message m JOIN geekchat.chat_room r ON r.id = m.chat_room_id AND r.last_message_at = m.created_at WHERE r.id = ?", roomId))
        assertTrue(ChronoUnit.MICROS.between(message.createdAt, rooms.findById(roomId)!!.lastMessageAt).let { it in -1..1 })
    }

    // Two sends at once: the one that got its time first can be the one that finishes last.
    @Test
    fun `sending does not move lastMessageAt back behind a later message`() {
        val roomId = room()
        val later = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS)

        // The later message is being stored: the send meets the room locked, with its old time still showing.
        val sending = transaction.execute {
            jdbc.update("UPDATE geekchat.chat_room SET last_message_at = ?::timestamptz WHERE id = ?", later.toString(), roomId)
            CompletableFuture.supplyAsync { send(roomId) }.also { awaitWaitingForLock() }
        }!!

        assertTrue(sending.get(30, TimeUnit.SECONDS).isRight)
        assertEquals(later, rooms.findById(roomId)!!.lastMessageAt)
    }

    // Clocks on Linux give nanoseconds and the columns keep microseconds; a room whose last message is mine must not
    // look unread because the two were rounded differently.
    @Test
    fun `the room's time and the sender's read position are rounded alike`() {
        val roomId = room()
        val at = Instant.parse("2030-01-01T00:00:00.123456789Z")

        assertTrue(rooms.recordMessageAt(roomId, at))
        assertTrue(members.advanceLastReadAt(me, roomId, at))

        assertEquals(rooms.findById(roomId)!!.lastMessageAt, members.findByUserIdAndChatRoomId(me, roomId)!!.lastReadAt)
    }

    /** The room expires after the sender was found to be a member and before the message is stored. */
    @Test
    fun `a message to a room that expired meanwhile is refused and leaves nothing behind`() {
        val roomId = room(expiresAt = Instant.now().minus(1, ChronoUnit.HOURS))

        // The expiry holds the room until this transaction commits, so the message always comes second.
        val sending = transaction.execute {
            expiration.processExpiringRooms()
            CompletableFuture.supplyAsync { send(roomId) }.also { awaitWaitingForLock() }
        }!!
        val result = sending.get(30, TimeUnit.SECONDS)

        assertEquals(1, count("SELECT count(*) FROM geekchat.chat_room WHERE id = ? AND deleted_at IS NOT NULL", roomId), "the room is back")
        // The same answer as a message sent a moment later.
        assertEquals(Either.Left(ChatError.NotRoomMember(me, roomId)), result)
        assertEquals(0, count("SELECT count(*) FROM geekchat.message WHERE chat_room_id = ?", roomId), "nobody would ever clean it up")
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
