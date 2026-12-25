package com.geekchat.server.websocket.presentation
import com.geekchat.server.room.domain.event.*
import com.geekchat.server.chat.domain.event.*

import com.geekchat.server.websocket.application.port.out.WebSocketBroadcaster
import com.geekchat.server.room.domain.event.RoomMemberJoined
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class ChatEventListener(
    private val broadcaster: WebSocketBroadcaster,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * Subscribe the user's live sessions to the room once the membership is committed. Before that, a join that
     * rolls back would leave a non-member receiving the room's messages until they disconnect. Not @Async: the
     * user must be subscribed before the join response goes out.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRoomMemberJoined(event: RoomMemberJoined) {
        broadcaster.joinRoom(event.userId, event.roomId)
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onMessageSent(event: MessageSent) {
        broadcaster.broadcastToRoom(
            roomId = event.roomId,
            message = WsOutMessage(
                type = "new_message",
                data = mapOf(
                    "id" to event.messageId,
                    "roomId" to event.roomId,
                    "senderId" to event.senderId,
                    "content" to event.content, // message body — delivered to room members (never logged)
                    "type" to event.messageType.name,
                    "createdAt" to event.createdAt.toString(),
                    "expiresAt" to event.expiresAt?.toString(),
                    "replyToMessageId" to event.replyToMessageId,
                    "burnAfterRead" to event.burnAfterRead,
                ),
            ),
        )

        log.info(
            "message_broadcast roomId={} senderId={} messageId={}",
            event.roomId, event.senderId, event.messageId,
        )
    }

    /** Burn-on-Read fires once when a non-sender reads the message → hard-deleted. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onMessageBurned(event: MessageBurned) {
        broadcaster.broadcastToRoom(
            roomId = event.roomId,
            message = WsOutMessage(
                type = "message_burned",
                data = mapOf("roomId" to event.roomId, "messageId" to event.messageId),
            ),
        )
        log.info("message_burned_broadcast roomId={} messageId={}", event.roomId, event.messageId)
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onMessageRead(event: MessageRead) {
        broadcaster.broadcastToRoom(
            roomId = event.roomId,
            message = WsOutMessage(
                type = "read_update",
                data = mapOf(
                    "roomId" to event.roomId,
                    "userId" to event.userId,
                    "lastReadAt" to event.lastReadAt.toString(),
                ),
            ),
        )
    }

    @Async
    @EventListener
    fun onRoomExpiring(event: RoomExpiring) {
        broadcaster.broadcastToRoom(
            roomId = event.roomId,
            message = WsOutMessage(
                type = "room_expiring",
                data = mapOf(
                    "roomId" to event.roomId,
                    "roomName" to event.roomName,
                    "expiresAt" to event.expiresAt.toString(),
                ),
            ),
        )
        log.info("room_expiring_broadcast roomId={} expiresAt={}", event.roomId, event.expiresAt)
    }

    // After the commit, like new_message: a client that refetches on room_expired must not get the room back,
    // and a delete that rolls back must not be announced.
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRoomExpired(event: RoomExpired) {
        broadcaster.broadcastToRoom(
            roomId = event.roomId,
            message = WsOutMessage(
                type = "room_expired",
                data = mapOf("roomId" to event.roomId, "roomName" to event.roomName),
            ),
        )
        log.info("room_expired_broadcast roomId={}", event.roomId)
    }

    // After the commit, for the same reason as room_expired: the scheduler hard-deletes in the same transaction.
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onMessageExpired(event: MessageExpired) {
        broadcaster.broadcastToRoom(
            roomId = event.roomId,
            message = WsOutMessage(
                type = "message_expired",
                data = mapOf("roomId" to event.roomId, "messageIds" to event.messageIds),
            ),
        )
        log.info("message_expired_broadcast roomId={} count={}", event.roomId, event.messageIds.size)
    }
}
