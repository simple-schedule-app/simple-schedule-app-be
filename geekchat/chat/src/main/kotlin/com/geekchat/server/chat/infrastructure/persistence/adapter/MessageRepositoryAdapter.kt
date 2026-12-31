package com.geekchat.server.chat.infrastructure.persistence.adapter

import com.geekchat.server.chat.infrastructure.persistence.repository.SpringDataMessageRepository
import com.geekchat.server.chat.domain.repository.MessageRepository
import com.geekchat.server.chat.domain.repository.PaginationDirection
import com.geekchat.server.chat.domain.model.Message
import org.springframework.dao.DuplicateKeyException
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit

@Repository
class MessageRepositoryAdapter(
    private val jpaRepository: SpringDataMessageRepository,
) : MessageRepository {

    override fun findById(id: String): Message? =
        jpaRepository.findById(id).orElse(null)?.toDomain()

    override fun findByClientMessageId(clientMessageId: String): Message? =
        jpaRepository.findByClientMessageId(clientMessageId)?.toDomain()

    override fun findByRoomId(
        roomId: String,
        cursor: Instant?,
        limit: Int,
        direction: PaginationDirection,
    ): List<Message> {
        val pageable = PageRequest.of(0, limit)
        val entities = if (cursor == null) {
            jpaRepository.findByRoomIdLatest(roomId, pageable)
        } else {
            when (direction) {
                PaginationDirection.BACKWARD -> jpaRepository.findByRoomIdBefore(roomId, cursor, pageable)
                PaginationDirection.FORWARD -> jpaRepository.findByRoomIdAfter(roomId, cursor, pageable)
            }
        }
        return entities.map { it.toDomain() }
    }

    // Needs the caller's transaction. Do not make it @Transactional: the exception would then mark that transaction for
    // rollback, and the caller goes on with it.
    override fun save(message: Message): Message {
        // Microseconds, as the columns keep them, so that what is returned is what is stored.
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val stamped = message.copy(createdAt = now, updatedAt = now, expiresAt = message.expiresAt?.truncatedTo(ChronoUnit.MICROS))
        if (jpaRepository.insertUnlessSent(stamped) == 0) {
            throw DuplicateKeyException("client_message_id is taken: ${message.clientMessageId}")
        }
        return stamped
    }

    override fun findExpiredMessages(now: Instant): List<Message> =
        jpaRepository.findExpiredMessages(now).map { it.toDomain() }

    @Transactional
    override fun hardDeleteByIds(ids: List<String>) {
        if (ids.isNotEmpty()) {
            ids.chunked(100).forEach { batch -> jpaRepository.hardDeleteByIds(batch) }
        }
    }

    @Transactional
    override fun softDeleteByRoomId(roomId: String, now: Instant) {
        jpaRepository.softDeleteByRoomId(roomId, now)
    }
}
