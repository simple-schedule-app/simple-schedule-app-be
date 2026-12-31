package com.geekchat.server.room.infrastructure.persistence.adapter

import com.geekchat.server.room.domain.repository.InviteJoinLock
import com.geekchat.server.room.infrastructure.persistence.repository.SpringDataInviteLinkRepository
import org.springframework.stereotype.Repository

/**
 * Locks all invite links of the joined room, not the chat_room row. Every join into a room then waits for the one
 * before it, whichever link it uses, and the id order keeps two joins from deadlocking. The chat_room row stays free:
 * each message insert takes a key-share lock on it through its foreign key, and a FOR UPDATE there would make sends
 * to the room wait for the whole join. Plain FOR UPDATE also parses on H2, where the tests run.
 */
@Repository
class InviteJoinLockAdapter(
    private val inviteLinkJpaRepository: SpringDataInviteLinkRepository,
) : InviteJoinLock {

    override fun lockForJoin(code: String) {
        inviteLinkJpaRepository.lockRoomLinksByCode(code)
    }
}
