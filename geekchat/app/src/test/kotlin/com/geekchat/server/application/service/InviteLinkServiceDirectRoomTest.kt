package com.geekchat.server.application.service

import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.common.presentation.web.toResponseEntity
import com.geekchat.server.room.application.service.InviteLinkService
import com.geekchat.server.room.domain.event.RoomMemberJoined
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.model.InviteLink
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.domain.repository.InviteLinkRepository
import com.geekchat.server.user.domain.repository.UserRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Invite links are a group-room feature: a direct (1:1) room gets no link and takes no one in through one. */
class InviteLinkServiceDirectRoomTest {

    private val inviteLinkRepository = mockk<InviteLinkRepository>()
    private val chatRoomRepository = mockk<ChatRoomRepository>()
    private val chatRoomMemberRepository = mockk<ChatRoomMemberRepository>()
    private val eventPublisher = mockk<ApplicationEventPublisher> { every { publishEvent(any<RoomMemberJoined>()) } just runs }
    private val service = InviteLinkService(
        inviteLinkRepository, chatRoomRepository, chatRoomMemberRepository, mockk<UserRepository>(), eventPublisher,
    )
    private val directRoom = ChatRoom(id = "d1", type = ChatRoomType.DIRECT)

    @Test
    fun `createInviteLink refuses a direct room`() {
        every { chatRoomRepository.findById("d1") } returns directRoom
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "d1") } returns true
        every { inviteLinkRepository.save(any()) } answers { firstArg() }

        val result = service.createInviteLink("d1", "u1")

        assertTrue(result.isLeft, "result=$result")
        assertTrue((result as Either.Left).value is ChatError.InviteNotAllowedForDirectRoom)
        verify(exactly = 0) { inviteLinkRepository.save(any()) }
    }

    @Test
    fun `createInviteLink still answers a non-member of a direct room with NotRoomMember`() {
        every { chatRoomRepository.findById("d1") } returns directRoom
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u9", "d1") } returns false

        val result = service.createInviteLink("d1", "u9")

        assertTrue((result as Either.Left).value is ChatError.NotRoomMember, "result=$result")
    }

    @Test
    fun `the refusal is a 400 in the REST error contract`() {
        val response = ChatError.InviteNotAllowedForDirectRoom("d1").toResponseEntity()

        assertEquals(400, response.statusCode.value())
        assertEquals("Bad Request", response.body!!.error)
    }

    @Test
    fun `joinByInviteCode refuses a link that points at a direct room`() {
        val link = InviteLink(
            id = "l1", code = "DIRECT01", roomId = "d1", creatorId = "u1",
            expiresAt = Instant.now().plus(1, ChronoUnit.DAYS),
        )
        every { inviteLinkRepository.findByCode("DIRECT01") } returns link
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u3", "d1") } returns false
        every { chatRoomRepository.findById("d1") } returns directRoom
        // One seat open, as if the room had dropped below two members: the member cap alone would let u3 in.
        every { chatRoomRepository.countMembers("d1") } returns 1
        every { chatRoomMemberRepository.save(any()) } answers { firstArg() }
        every { inviteLinkRepository.save(any()) } answers { firstArg() }
        every { chatRoomMemberRepository.findAllByChatRoomId("d1") } returns emptyList()

        val result = service.joinByInviteCode("DIRECT01", "u3")

        assertTrue(result.isLeft, "result=$result")
        assertTrue((result as Either.Left).value is ChatError.InviteNotAllowedForDirectRoom)
        verify(exactly = 0) { chatRoomMemberRepository.save(any()) }
        verify(exactly = 0) { eventPublisher.publishEvent(any<RoomMemberJoined>()) }
    }
}
