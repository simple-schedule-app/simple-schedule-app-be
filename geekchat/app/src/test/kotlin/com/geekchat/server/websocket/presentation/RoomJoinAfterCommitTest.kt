package com.geekchat.server.websocket.presentation

import com.geekchat.server.room.application.service.ChatRoomService
import com.geekchat.server.room.application.service.InviteLinkService
import com.geekchat.server.room.domain.event.RoomMemberJoined
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.model.InviteLink
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.domain.repository.InviteLinkRepository
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * A user's sessions get a room's messages only once the membership is committed: a join that rolls back must not
 * leave a non-member listening.
 */
@SpringBootTest
@ActiveProfiles("test", "dev")
class RoomJoinAfterCommitTest {

    @Autowired lateinit var eventPublisher: ApplicationEventPublisher
    @Autowired lateinit var transactionManager: PlatformTransactionManager
    @Autowired lateinit var sessionManager: WebSocketSessionManager
    @Autowired lateinit var inviteLinkService: InviteLinkService
    @Autowired lateinit var chatRoomService: ChatRoomService
    @Autowired lateinit var inviteLinkRepository: InviteLinkRepository
    @Autowired lateinit var chatRoomRepository: ChatRoomRepository
    @Autowired lateinit var userRepository: UserRepository

    private fun newUser(): String = userRepository.save(User(id = UUID.randomUUID().toString(), nickname = "Joiner")).id

    /** A group room with an invite link; returns the room id and the code. */
    private fun roomWithLink(): Pair<String, String> {
        val room = chatRoomRepository.save(ChatRoom(id = UUID.randomUUID().toString(), type = ChatRoomType.GROUP, name = "Join"))
        val link = inviteLinkRepository.save(
            InviteLink(
                id = UUID.randomUUID().toString(), code = InviteLink.generateCode(), roomId = room.id,
                creatorId = newUser(), expiresAt = Instant.now().plus(24, ChronoUnit.HOURS),
            ),
        )
        return room.id to link.code
    }

    @Test
    fun `a join subscribes the user when it commits, not before, and before the caller continues`() {
        val userId = UUID.randomUUID().toString()

        TransactionTemplate(transactionManager).executeWithoutResult {
            eventPublisher.publishEvent(RoomMemberJoined(userId = userId, roomId = "room"))
            assertEquals(emptySet<String>(), sessionManager.getUserRooms(userId), "subscribed before commit")
        }

        // No waiting: the join response goes out after this point, and the client may send right away.
        assertEquals(setOf("room"), sessionManager.getUserRooms(userId))
    }

    // The three below go through the services: an event published outside a transaction would be dropped silently.

    @Test
    fun `joining by invite link subscribes the user`() {
        val (roomId, code) = roomWithLink()
        val userId = newUser()

        assertTrue(inviteLinkService.joinByInviteCode(code, userId).isRight)

        assertEquals(setOf(roomId), sessionManager.getUserRooms(userId))
    }

    @Test
    fun `joining by invite link does not subscribe the user when it rolls back`() {
        val (_, code) = roomWithLink()
        val userId = newUser()

        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            assertTrue(inviteLinkService.joinByInviteCode(code, userId).isRight)
            status.setRollbackOnly()
        }

        assertEquals(emptySet<String>(), sessionManager.getUserRooms(userId))
    }

    @Test
    fun `creating a room subscribes every member`() {
        val (creator, member) = newUser() to newUser()

        val created = chatRoomService.createRoom(creator, listOf(member), name = "Group").getOrNull()!!

        assertEquals(setOf(created.room.id), sessionManager.getUserRooms(creator))
        assertEquals(setOf(created.room.id), sessionManager.getUserRooms(member))
    }
}
