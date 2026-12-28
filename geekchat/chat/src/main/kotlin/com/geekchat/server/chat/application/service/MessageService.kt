package com.geekchat.server.chat.application.service
import com.geekchat.server.chat.domain.event.*

import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.chat.domain.repository.MessageRepository
import com.geekchat.server.chat.domain.repository.PaginationDirection
import com.geekchat.server.user.domain.repository.UserRepository
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.chat.domain.model.Message
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.interceptor.TransactionAspectSupport
import java.time.Instant
import java.util.UUID

data class MessageWithSender(
    val message: Message,
    val senderNickname: String,
)

@Service
class MessageService(
    private val messageRepository: MessageRepository,
    private val chatRoomRepository: ChatRoomRepository,
    private val chatRoomMemberRepository: ChatRoomMemberRepository,
    private val userRepository: UserRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun sendMessage(
        roomId: String,
        senderId: String,
        content: String,
        clientMessageId: String,
        ttlSeconds: Long = 0,
        replyToMessageId: String? = null,
        burnAfterRead: Boolean = false,
    ): Either<ChatError, Message> {
        // Idempotency: a retry of the same send gets the stored message back.
        messageRepository.findByClientMessageId(clientMessageId)?.let {
            return retryOf(it, roomId, senderId, clientMessageId)
        }

        if (!chatRoomMemberRepository.existsByUserIdAndChatRoomId(senderId, roomId)) {
            return Either.Left(ChatError.NotRoomMember(senderId, roomId))
        }

        if (content.isBlank()) {
            return Either.Left(ChatError.EmptyMessage())
        }

        if (content.length > Message.MAX_CONTENT_LENGTH) {
            return Either.Left(ChatError.MessageTooLong(Message.MAX_CONTENT_LENGTH))
        }

        // Reply target validation: must exist and belong to the same room.
        if (replyToMessageId != null) {
            val replyTo = messageRepository.findById(replyToMessageId)
                ?: return Either.Left(ChatError.MessageNotFound(replyToMessageId))
            if (replyTo.chatRoomId != roomId) {
                // Same error to avoid leaking room membership info.
                return Either.Left(ChatError.MessageNotFound(replyToMessageId))
            }
        }

        val expiresAt = if (ttlSeconds > 0) Instant.now().plusSeconds(ttlSeconds) else null

        val message = Message(
            id = UUID.randomUUID().toString(),
            chatRoomId = roomId,
            senderId = senderId,
            clientMessageId = clientMessageId,
            content = content,
            expiresAt = expiresAt,
            replyToMessageId = replyToMessageId,
            burnAfterRead = burnAfterRead,
        )

        val saved = try {
            messageRepository.save(message)
        } catch (_: DuplicateKeyException) {
            // The same clientMessageId was being stored when we looked for it above.
            log.info("client_message_id_race roomId={} senderId={} clientMessageId={}", roomId, senderId, clientMessageId)
            // Taken but not found: by a message of an expired room. Sending again cannot help; a new id can.
            val existing = messageRepository.findByClientMessageId(clientMessageId)
                ?: return Either.Left(ChatError.MessageNotFound(clientMessageId))
            return retryOf(existing, roomId, senderId, clientMessageId)
        }

        if (!chatRoomRepository.recordMessageAt(roomId, saved.createdAt)) {
            // The room expired after the membership check. Undo the message, which nothing would clean up any more, and
            // answer as if it had come a moment later.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()
            log.info("message_refused_room_expired roomId={} senderId={} clientMessageId={}", roomId, senderId, clientMessageId)
            return Either.Left(ChatError.NotRoomMember(senderId, roomId))
        }

        // Whoever writes in a room has read it. The same instant as lastMessageAt, or the sender's own message would
        // look unread to them. No MessageRead: the sender's sessions learn it from new_message.
        chatRoomMemberRepository.advanceLastReadAt(senderId, roomId, saved.createdAt)

        // Publish domain event (broadcast happens AFTER_COMMIT)
        eventPublisher.publishEvent(
            MessageSent(
                messageId = saved.id,
                roomId = roomId,
                senderId = senderId,
                content = saved.content, // carried to the new_message broadcast (never logged)
                messageType = saved.type,
                createdAt = saved.createdAt,
                clientMessageId = clientMessageId,
                expiresAt = saved.expiresAt,
                replyToMessageId = saved.replyToMessageId,
                burnAfterRead = saved.burnAfterRead,
            ),
        )

        log.info(
            "message_sent roomId={} senderId={} clientMessageId={} messageId={}",
            roomId, senderId, clientMessageId, saved.id,
        )

        return Either.Right(saved)
    }

    /**
     * Burn-on-Read: when a non-sender reads a burn message, hard-delete it
     * and broadcast `message_burned` to the room. Idempotent on repeat reads.
     *
     * Private: it checks neither the room nor membership, so it is safe only behind [markAsRead]'s checks
     * (review C1). Runs inside markAsRead's transaction.
     */
    private fun handleBurnAfterReadOnAck(messageId: String, readerId: String): Either<ChatError, Unit> {
        val message = messageRepository.findById(messageId) ?: return Either.Right(Unit)
        if (!message.burnAfterRead) return Either.Right(Unit)
        if (message.senderId == readerId) return Either.Right(Unit)

        messageRepository.hardDeleteByIds(listOf(messageId))
        eventPublisher.publishEvent(
            MessageBurned(roomId = message.chatRoomId, messageId = messageId),
        )
        log.info("message_burned roomId={} messageId={} readerId={}", message.chatRoomId, messageId, readerId)
        return Either.Right(Unit)
    }

    /**
     * `client_message_id` is unique across all rooms and senders, so a hit is a retry only when it is the same
     * sender's message in the same room. Anything else is rejected: returning it would hand another user's message
     * id back as this sender's `message_ack.serverId` (review C1c). The error echoes only the caller's own id.
     */
    private fun retryOf(
        existing: Message,
        roomId: String,
        senderId: String,
        clientMessageId: String,
    ): Either<ChatError, Message> {
        if (existing.senderId == senderId && existing.chatRoomId == roomId) {
            return Either.Right(existing)
        }
        log.warn(
            "client_message_id_conflict roomId={} senderId={} clientMessageId={}",
            roomId, senderId, clientMessageId,
        )
        return Either.Left(ChatError.MessageNotFound(clientMessageId))
    }

    @Transactional
    fun markAsRead(
        roomId: String,
        userId: String,
        lastReadMessageId: String,
    ): Either<ChatError, Unit> {
        val message = messageRepository.findById(lastReadMessageId)
            ?: return Either.Left(ChatError.MessageNotFound(lastReadMessageId))

        val member = chatRoomMemberRepository.findByUserIdAndChatRoomId(userId, roomId)
            ?: return Either.Left(ChatError.NotRoomMember(userId, roomId))

        // The read marker and burn-on-read apply only to a message of this room. Without this a member of any
        // room could hard-delete another room's burn-after-read message (review C1). Checked after membership so
        // a non-member cannot probe which room a message is in, and with the same error as a missing message.
        if (message.chatRoomId != roomId) {
            return Either.Left(ChatError.MessageNotFound(lastReadMessageId))
        }

        // `member` only spares the write when it already says so; the database decides whether the position moves.
        val alreadyRead = member.withMarkReadAt(message.createdAt) === member
        if (!alreadyRead && chatRoomMemberRepository.advanceLastReadAt(userId, roomId, message.createdAt)) {
            eventPublisher.publishEvent(
                MessageRead(
                    roomId = roomId,
                    userId = userId,
                    lastReadAt = message.createdAt,
                ),
            )
        }

        // Burn-on-Read: also burn the read target itself (if it's a burn-after-read msg
        // sent by someone else).
        handleBurnAfterReadOnAck(lastReadMessageId, userId)

        return Either.Right(Unit)
    }

    fun getMessages(
        roomId: String,
        userId: String,
        cursor: Instant?,
        limit: Int,
        direction: PaginationDirection,
    ): Either<ChatError, List<MessageWithSender>> {
        chatRoomRepository.findById(roomId)
            ?: return Either.Left(ChatError.RoomNotFound(roomId))

        if (!chatRoomMemberRepository.existsByUserIdAndChatRoomId(userId, roomId)) {
            return Either.Left(ChatError.NotRoomMember(userId, roomId))
        }

        val cappedLimit = limit.coerceIn(1, 100)

        val messages = messageRepository.findByRoomId(
            roomId = roomId,
            cursor = cursor,
            limit = cappedLimit,
            direction = direction,
        )

        val senderCache = mutableMapOf<String, String>()
        val result = messages.map { message ->
            val nickname = senderCache.getOrPut(message.senderId) {
                userRepository.findById(message.senderId)?.nickname ?: "Unknown"
            }
            MessageWithSender(message = message, senderNickname = nickname)
        }

        return Either.Right(result)
    }
}
