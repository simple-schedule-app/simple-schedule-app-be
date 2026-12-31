package com.geekchat.server.chat.domain.repository

import com.geekchat.server.chat.domain.model.Message
import java.time.Instant

interface MessageRepository {
    fun findById(id: String): Message?
    fun findByClientMessageId(clientMessageId: String): Message?
    fun findByRoomId(
        roomId: String,
        cursor: Instant? = null,
        limit: Int = 50,
        direction: PaginationDirection = PaginationDirection.BACKWARD,
    ): List<Message>

    /**
     * Stores a new message, stamped with the time of storing. Throws DuplicateKeyException if its clientMessageId is
     * taken, also by a send that was still going on; the transaction can go on and read that message.
     */
    fun save(message: Message): Message

    fun findExpiredMessages(now: Instant): List<Message>
    fun hardDeleteByIds(ids: List<String>)
    fun softDeleteByRoomId(roomId: String, now: Instant)
}

enum class PaginationDirection {
    FORWARD,
    BACKWARD,
}
