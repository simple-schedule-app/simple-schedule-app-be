package com.geekchat.server.application.service

import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.chat.domain.event.MessageBurned
import com.geekchat.server.chat.domain.event.MessageRead
import com.geekchat.server.chat.domain.event.MessageSent
import com.geekchat.server.chat.domain.model.Message
import com.geekchat.server.chat.domain.repository.MessageRepository
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

/** When a member's read position moves, and who is told. ReadPositionIntegrationTest covers what the database does. */
class MessageServiceReadPositionTest {

    private val storedAt = Instant.parse("2030-01-01T00:00:00.123456789Z")
    private val events = mutableListOf<Any>()
    private val savedRoom = slot<ChatRoom>()

    private val messages = mockk<MessageRepository> {
        every { findByClientMessageId(any()) } returns null
        // The time is decided when the row is stored, not when the service builds the message.
        every { save(any()) } answers { firstArg<Message>().copy(createdAt = storedAt) }
        justRun { hardDeleteByIds(any()) }
    }
    private val rooms = mockk<ChatRoomRepository> {
        every { findById("room") } returns ChatRoom(id = "room", type = ChatRoomType.DIRECT)
        every { save(capture(savedRoom)) } answers { firstArg() }
    }
    private val members = mockk<ChatRoomMemberRepository> {
        every { existsByUserIdAndChatRoomId("me", "room") } returns true
        every { findByUserIdAndChatRoomId("me", "room") } returns ChatRoomMember(id = "mb", userId = "me", chatRoomId = "room")
        every { advanceLastReadAt(any(), any(), any()) } returns true
    }
    private val publisher = mockk<ApplicationEventPublisher> { every { publishEvent(any<Any>()) } answers { events += firstArg<Any>() } }

    private val service = MessageService(messages, rooms, members, mockk(), publisher)

    private fun stored(id: String, sender: String, room: String = "room", burn: Boolean = false) = Message(
        id = id, chatRoomId = room, senderId = sender, clientMessageId = "cid", content = "hi", burnAfterRead = burn, createdAt = storedAt,
    ).also { every { messages.findById(id) } returns it }

    private fun assertPositionUntouched() = verify(exactly = 0) { members.advanceLastReadAt(any(), any(), any()) }

    @Test
    fun `sending moves the sender's position to the same instant as the room's lastMessageAt`() {
        assertTrue(service.sendMessage("room", "me", "hi", "cid").isRight)

        verify(exactly = 1) { members.advanceLastReadAt("me", "room", storedAt) }
        assertEquals(storedAt, savedRoom.captured.lastMessageAt)
    }

    @Test
    fun `sending announces the message only, not the sender's position`() {
        service.sendMessage("room", "me", "hi", "cid")

        assertEquals(listOf(MessageSent::class), events.map { it::class })
    }

    @Test
    fun `a message is sent even if the sender has already read past it`() {
        every { members.advanceLastReadAt(any(), any(), any()) } returns false

        assertTrue(service.sendMessage("room", "me", "hi", "cid").isRight)
        assertEquals(1, events.size)
    }

    @Test
    fun `a retried send does not move the position`() {
        every { messages.findByClientMessageId("cid") } returns stored("m1", sender = "me")

        assertTrue(service.sendMessage("room", "me", "hi", "cid").isRight)
        assertPositionUntouched()
    }

    @Test
    fun `a send that lost the race to its own retry does not move the position`() {
        every { messages.findByClientMessageId("cid") } returnsMany listOf(null, stored("m1", sender = "me"))
        every { messages.save(any()) } throws DataIntegrityViolationException("duplicate client_message_id")

        assertTrue(service.sendMessage("room", "me", "hi", "cid").isRight)
        assertPositionUntouched()
    }

    @Test
    fun `reading a message moves the position to it and announces it`() {
        stored("m1", sender = "peer")

        assertTrue(service.markAsRead("room", "me", "m1").isRight)

        verify(exactly = 1) { members.advanceLastReadAt("me", "room", storedAt) }
        assertEquals(listOf(MessageRead(roomId = "room", userId = "me", lastReadAt = storedAt)), events)
    }

    @Test
    fun `reading that did not move the position is not announced, but still burns the message`() {
        stored("m1", sender = "peer", burn = true)
        every { members.advanceLastReadAt(any(), any(), any()) } returns false

        assertTrue(service.markAsRead("room", "me", "m1").isRight)

        assertEquals(listOf(MessageBurned(roomId = "room", messageId = "m1")), events)
        verify(exactly = 1) { messages.hardDeleteByIds(listOf("m1")) }
    }

    @Test
    fun `a message of another room does not move the position`() {
        stored("m-other", sender = "peer", room = "other")

        assertTrue(service.markAsRead("room", "me", "m-other").isLeft)
        assertPositionUntouched()
    }
}
