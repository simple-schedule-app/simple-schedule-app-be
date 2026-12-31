package com.geekchat.server.room.infrastructure.persistence.repository

import com.geekchat.server.room.infrastructure.persistence.entity.ChatRoomMemberJpaEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface SpringDataChatRoomMemberRepository : JpaRepository<ChatRoomMemberJpaEntity, String> {
    fun findByUserIdAndChatRoomId(userId: String, chatRoomId: String): ChatRoomMemberJpaEntity?
    fun findAllByChatRoomId(chatRoomId: String): List<ChatRoomMemberJpaEntity>
    fun findAllByUserId(userId: String): List<ChatRoomMemberJpaEntity>
    fun existsByUserIdAndChatRoomId(userId: String, chatRoomId: String): Boolean
    fun deleteAllByChatRoomId(chatRoomId: String)

    // Flushed first so that a room changed earlier in the transaction is written, and its row locked, before the
    // member's: the order RoomExpirationScheduler takes them in.
    @Modifying(flushAutomatically = true)
    @Query(
        """
        UPDATE ChatRoomMemberJpaEntity m SET m.lastReadAt = :readAt, m.updatedAt = :now
        WHERE m.user.id = :userId AND m.chatRoom.id = :chatRoomId
        AND (m.lastReadAt IS NULL OR m.lastReadAt < :readAt)
        """,
    )
    fun advanceLastReadAt(userId: String, chatRoomId: String, readAt: Instant, now: Instant): Int
}
