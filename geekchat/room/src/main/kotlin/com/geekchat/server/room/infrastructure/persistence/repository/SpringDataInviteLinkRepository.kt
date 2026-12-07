package com.geekchat.server.room.infrastructure.persistence.repository

import com.geekchat.server.room.infrastructure.persistence.entity.InviteLinkJpaEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface SpringDataInviteLinkRepository : JpaRepository<InviteLinkJpaEntity, String> {
    fun findByCode(code: String): InviteLinkJpaEntity?

    /** Locks every invite link of the room that [code] belongs to, in id order, until the transaction ends. */
    @Query(
        value = """
            SELECT id FROM {h-schema}invite_link
            WHERE room_id = (SELECT room_id FROM {h-schema}invite_link WHERE code = :code)
            ORDER BY id
            FOR UPDATE
        """,
        nativeQuery = true,
    )
    fun lockRoomLinksByCode(code: String): List<String>
}
