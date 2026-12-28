package com.geekchat.server.chat.domain.model

import java.time.Instant

data class Message(
    val id: String,
    val chatRoomId: String,
    val senderId: String,
    val clientMessageId: String,
    val content: String,
    val type: MessageType = MessageType.TEXT,
    val expiresAt: Instant? = null,
    val replyToMessageId: String? = null,
    val burnAfterRead: Boolean = false,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
    val deletedAt: Instant? = null,
) {
    companion object {
        /**
         * Longest content a user can send, in UTF-16 units as received (`.length` in Kotlin and JS), so an emoji
         * counts as two. Checked when a message is sent, not in the constructor: rows stored before the limit
         * must still load. The clients must use the same number, so do not change it here alone.
         */
        const val MAX_CONTENT_LENGTH = 4_000
    }
}
