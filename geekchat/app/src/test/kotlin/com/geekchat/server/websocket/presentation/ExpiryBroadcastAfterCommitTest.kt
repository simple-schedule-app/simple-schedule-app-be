package com.geekchat.server.websocket.presentation

import com.geekchat.server.chat.domain.event.MessageExpired
import com.geekchat.server.room.domain.event.RoomExpired
import com.geekchat.server.websocket.application.port.out.WebSocketBroadcaster
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CopyOnWriteArrayList

/**
 * message_expired and room_expired leave only after the deleting transaction commits (S11): a client that refetches on
 * the event must not get the deleted rows back, and a delete that rolls back must not be announced.
 */
@SpringBootTest
@ActiveProfiles("test", "dev")
@Import(ExpiryBroadcastAfterCommitTest.RecordingBroadcasterConfig::class)
class ExpiryBroadcastAfterCommitTest {

    /** Records each room broadcast as "type:roomId". */
    class RecordingBroadcaster : WebSocketBroadcaster {
        val sent = CopyOnWriteArrayList<String>()

        override fun broadcastToRoom(roomId: String, message: Any, excludeUserId: String?) {
            sent += "${(message as WsOutMessage).type}:$roomId"
        }

        override fun broadcastToUser(userId: String, message: Any) {}

        override fun isUserOnline(userId: String) = false

        override fun joinRoom(userId: String, roomId: String) {}
    }

    @TestConfiguration
    class RecordingBroadcasterConfig {
        @Bean
        @Primary
        fun recordingBroadcaster() = RecordingBroadcaster()
    }

    @Autowired lateinit var eventPublisher: ApplicationEventPublisher
    @Autowired lateinit var transactionManager: PlatformTransactionManager
    @Autowired lateinit var broadcaster: RecordingBroadcaster

    private fun sentWithin(entry: String, millis: Long): Boolean {
        val deadline = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < deadline) {
            if (entry in broadcaster.sent) return true
            Thread.sleep(20)
        }
        return entry in broadcaster.sent
    }

    private fun assertSentOnlyAfterCommit(event: Any, entry: String) {
        TransactionTemplate(transactionManager).executeWithoutResult {
            eventPublisher.publishEvent(event)
            // An @Async @EventListener sends within this window, while the delete is still uncommitted.
            assertFalse(sentWithin(entry, 300), "sent before commit: ${broadcaster.sent}")
        }
        assertTrue(sentWithin(entry, 3_000), "not sent after commit: ${broadcaster.sent}")
    }

    private fun assertNotSentOnRollback(event: Any, entry: String) {
        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            eventPublisher.publishEvent(event)
            status.setRollbackOnly()
        }
        assertFalse(sentWithin(entry, 500), "sent although rolled back: ${broadcaster.sent}")
    }

    @Test
    fun `message_expired is sent only after the delete commits`() =
        assertSentOnlyAfterCommit(MessageExpired(roomId = "s11-commit", messageIds = listOf("m1")), "message_expired:s11-commit")

    @Test
    fun `message_expired is not sent when the delete rolls back`() =
        assertNotSentOnRollback(MessageExpired(roomId = "s11-rollback", messageIds = listOf("m1")), "message_expired:s11-rollback")

    @Test
    fun `room_expired is sent only after the room delete commits`() =
        assertSentOnlyAfterCommit(RoomExpired(roomId = "s11-room-commit", roomName = "R"), "room_expired:s11-room-commit")

    @Test
    fun `room_expired is not sent when the room delete rolls back`() =
        assertNotSentOnRollback(RoomExpired(roomId = "s11-room-rollback", roomName = "R"), "room_expired:s11-room-rollback")
}
