package com.geekchat.server.application.service

import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.chat.domain.repository.MessageRepository
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher

/** The limit counts UTF-16 units of the content exactly as received, the same as `.length` in JS and Kotlin. */
class MessageContentLengthTest {

    private val max = Message.MAX_CONTENT_LENGTH
    private val messages = mockk<MessageRepository> {
        every { findByClientMessageId(any()) } returns null
        every { save(any()) } answers { firstArg() }
    }
    private val rooms = mockk<ChatRoomRepository> { every { recordMessageAt(any(), any()) } returns true }
    private val members = mockk<ChatRoomMemberRepository> {
        every { existsByUserIdAndChatRoomId("member", "room") } returns true
        every { existsByUserIdAndChatRoomId("stranger", "room") } returns false
        every { advanceLastReadAt(any(), any(), any()) } returns true
    }
    private val events = mockk<ApplicationEventPublisher>(relaxed = true)
    private val service = MessageService(messages, rooms, members, mockk(), events)

    private fun send(content: String, sender: String = "member") = service.sendMessage("room", sender, content, "cid")

    private fun assertRejected(content: String) {
        val error = (send(content) as Either.Left).value
        assertEquals(ChatError.MessageTooLong(max), error)
        assertEquals("Message too long (max $max)", error.message)
        verify(exactly = 0) { messages.save(any()) }
        verify(exactly = 0) { events.publishEvent(any<Any>()) }
    }

    @Test
    fun `content of exactly the limit is stored as is`() {
        val content = "가".repeat(max)

        assertEquals(content, (send(content) as Either.Right).value.content)
    }

    @Test
    fun `one more character is rejected and nothing is stored or broadcast`() = assertRejected("가".repeat(max + 1))

    @Test
    fun `an emoji counts as two`() {
        assertTrue(send("😀".repeat(max / 2)).isRight)
        clearCalls()
        assertRejected("😀".repeat(max / 2) + "a")
    }

    @Test
    fun `leading and trailing spaces count, since the content is stored untrimmed`() = assertRejected(" ".repeat(max) + "a")

    @Test
    fun `a retry of a longer message stored before the limit still gets it back`() {
        val old = Message(id = "m1", chatRoomId = "room", senderId = "member", clientMessageId = "cid", content = "a".repeat(max + 1))
        every { messages.findByClientMessageId("cid") } returns old

        assertEquals(old, (send(old.content) as Either.Right).value)
    }

    @Test
    fun `a stranger is told they are not a member, whatever the length`() {
        val error = (send("a".repeat(max + 1), sender = "stranger") as Either.Left).value

        assertEquals(ChatError.NotRoomMember("stranger", "room"), error)
    }

    private fun clearCalls() = io.mockk.clearMocks(messages, events, answers = false)
}
