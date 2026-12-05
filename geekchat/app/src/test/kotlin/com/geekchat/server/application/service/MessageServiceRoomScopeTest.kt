package com.geekchat.server.application.service

import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.chat.domain.repository.MessageRepository
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.user.domain.repository.UserRepository
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

/**
 * 메시지 ID나 clientMessageId만 믿고 다른 방, 다른 사람의 메시지를 건드리거나 돌려주지 않는다 (전체 검토 C1, C1c).
 *
 * - C1: `mark_read`가 메시지의 방과 요청한 방을 비교하지 않았다. 아무 방의 멤버면 다른 방의 burn 메시지를
 *   hard delete할 수 있었고, 자기 읽음 표시에도 다른 방 메시지의 시각이 들어갔다.
 * - C1c: `client_message_id`는 전역 unique인데 멱등 조회가 발신자와 방을 보지 않았다. 남의 clientMessageId로
 *   보내면 그 사람 메시지의 id가 `message_ack.serverId`로 돌아왔다.
 */
class MessageServiceRoomScopeTest {

    private val messageRepository = mockk<MessageRepository>()
    private val chatRoomRepository = mockk<ChatRoomRepository>()
    private val chatRoomMemberRepository = mockk<ChatRoomMemberRepository>()
    private val userRepository = mockk<UserRepository>()
    private val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)

    private val service = MessageService(
        messageRepository, chatRoomRepository, chatRoomMemberRepository, userRepository, eventPublisher,
    )

    private fun leftOf(result: Either<ChatError, *>): ChatError {
        assertFalse(result.isRight, "expected Left but was $result")
        return (result as Either.Left).value
    }

    // ────── C1: mark_read ──────

    @Test
    fun `markAsRead rejects a message from another room and neither burns it nor moves the read marker`() {
        val otherRoomBurn = Message(
            id = "m-other", chatRoomId = "r-other", senderId = "u2", clientMessageId = "c-other",
            content = "secret", burnAfterRead = true, createdAt = Instant.parse("2030-01-01T00:00:00Z"),
        )
        every { messageRepository.findById("m-other") } returns otherRoomBurn
        every { chatRoomMemberRepository.findByUserIdAndChatRoomId("u1", "r1") } returns
            ChatRoomMember(id = "mb1", userId = "u1", chatRoomId = "r1")
        every { chatRoomMemberRepository.save(any()) } answers { firstArg() }
        justRun { messageRepository.hardDeleteByIds(any()) }

        val result = service.markAsRead("r1", "u1", "m-other")

        // 없는 메시지와 같은 오류로 답해 다른 방 메시지 id의 존재를 확인해 주지 않는다
        assertEquals(ChatError.MessageNotFound("m-other"), leftOf(result))
        verify(exactly = 0) { messageRepository.hardDeleteByIds(any()) }
        verify(exactly = 0) { chatRoomMemberRepository.save(any()) }
        verify(exactly = 0) { eventPublisher.publishEvent(any<Any>()) }
    }

    // ────── C1c: sendMessage 멱등 조회 ──────

    @Test
    fun `sendMessage does not hand back another sender's message for a reused clientMessageId`() {
        every { messageRepository.findByClientMessageId("cid-taken") } returns
            Message(id = "m-victim", chatRoomId = "r1", senderId = "u2", clientMessageId = "cid-taken", content = "victim")
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "r1") } returns true

        val result = service.sendMessage("r1", "u1", "hello", "cid-taken")

        val error = leftOf(result)
        assertEquals(ChatError.MessageNotFound("cid-taken"), error)
        assertFalse(error.message.contains("m-victim"), "error must not echo the other message: ${error.message}")
        verify(exactly = 0) { messageRepository.save(any()) }
        verify(exactly = 0) { eventPublisher.publishEvent(any<Any>()) }
    }

    @Test
    fun `sendMessage does not treat the sender's own message in another room as a retry`() {
        every { messageRepository.findByClientMessageId("cid-1") } returns
            Message(id = "m-elsewhere", chatRoomId = "r-other", senderId = "u1", clientMessageId = "cid-1", content = "hi")
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "r1") } returns true

        val result = service.sendMessage("r1", "u1", "hi", "cid-1")

        assertEquals(ChatError.MessageNotFound("cid-1"), leftOf(result))
        verify(exactly = 0) { messageRepository.save(any()) }
    }

    @Test
    fun `sendMessage race fallback does not hand back another sender's message either`() {
        every { messageRepository.findByClientMessageId("cid-race") } returnsMany listOf(
            null,
            Message(id = "m-victim", chatRoomId = "r1", senderId = "u2", clientMessageId = "cid-race", content = "victim"),
        )
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "r1") } returns true
        every { messageRepository.save(any()) } throws DataIntegrityViolationException("duplicate client_message_id")

        val result = service.sendMessage("r1", "u1", "hello", "cid-race")

        assertEquals(ChatError.MessageNotFound("cid-race"), leftOf(result))
        verify(exactly = 0) { eventPublisher.publishEvent(any<Any>()) }
    }

    @Test
    fun `sendMessage race fallback still returns the sender's own message (positive control)`() {
        val own = Message(id = "m-own", chatRoomId = "r1", senderId = "u1", clientMessageId = "cid-race", content = "hello")
        every { messageRepository.findByClientMessageId("cid-race") } returnsMany listOf(null, own)
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "r1") } returns true
        every { messageRepository.save(any()) } throws DataIntegrityViolationException("duplicate client_message_id")

        val result = service.sendMessage("r1", "u1", "hello", "cid-race")

        assertEquals("m-own", result.getOrNull()?.id)
    }
}
