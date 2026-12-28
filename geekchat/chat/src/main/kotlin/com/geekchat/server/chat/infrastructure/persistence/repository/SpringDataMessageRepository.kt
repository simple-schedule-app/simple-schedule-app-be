package com.geekchat.server.chat.infrastructure.persistence.repository

import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.chat.infrastructure.persistence.entity.MessageJpaEntity
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface SpringDataMessageRepository : JpaRepository<MessageJpaEntity, String> {
    fun findByClientMessageId(clientMessageId: String): MessageJpaEntity?

    // Not save(): its INSERT waits for a flush, and a duplicate would then fail the transaction. This one runs at once,
    // waits for a send of the same message that is still going on, and returns 0 if that one is stored.
    // Native, since H2 does not read the ON CONFLICT that Hibernate writes. A new column has to be added here too.
    @Modifying
    @Query(
        nativeQuery = true,
        value = """
        INSERT INTO {h-schema}message (
            id, chat_room_id, sender_id, client_message_id, content, type,
            expires_at, reply_to_message_id, burn_after_read, created_at, updated_at
        ) VALUES (
            :#{#m.id}, :#{#m.chatRoomId}, :#{#m.senderId}, :#{#m.clientMessageId}, :#{#m.content}, :#{#m.type.name},
            CAST(:#{#m.expiresAt} AS timestamp(6) with time zone), CAST(:#{#m.replyToMessageId} AS varchar),
            :#{#m.burnAfterRead}, :#{#m.createdAt}, :#{#m.updatedAt}
        ) ON CONFLICT DO NOTHING
        """,
    )
    fun insertUnlessSent(m: Message): Int

    @Query(
        """
        SELECT m FROM MessageJpaEntity m
        WHERE m.chatRoom.id = :roomId AND m.createdAt < :cursor
        ORDER BY m.createdAt DESC
        """,
    )
    fun findByRoomIdBefore(roomId: String, cursor: Instant, pageable: Pageable): List<MessageJpaEntity>

    @Query(
        """
        SELECT m FROM MessageJpaEntity m
        WHERE m.chatRoom.id = :roomId AND m.createdAt > :cursor
        ORDER BY m.createdAt ASC
        """,
    )
    fun findByRoomIdAfter(roomId: String, cursor: Instant, pageable: Pageable): List<MessageJpaEntity>

    @Query(
        """
        SELECT m FROM MessageJpaEntity m
        WHERE m.chatRoom.id = :roomId
        ORDER BY m.createdAt DESC
        """,
    )
    fun findByRoomIdLatest(roomId: String, pageable: Pageable): List<MessageJpaEntity>

    @Query("SELECT m FROM MessageJpaEntity m WHERE m.expiresAt IS NOT NULL AND m.expiresAt <= :now")
    fun findExpiredMessages(now: Instant): List<MessageJpaEntity>

    @Modifying
    @Query("DELETE FROM MessageJpaEntity m WHERE m.id IN :ids")
    fun hardDeleteByIds(ids: List<String>)

    @Modifying
    @Query("UPDATE MessageJpaEntity m SET m.deletedAt = :now, m.updatedAt = :now WHERE m.chatRoom.id = :roomId AND m.deletedAt IS NULL")
    fun softDeleteByRoomId(roomId: String, now: Instant)
}
