package com.geekchat.server.websocket.presentation

import com.geekchat.server.auth.infrastructure.security.AccessTokenAuthenticator
import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.websocket.infrastructure.WebSocketBroadcasterAdapter
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * A refused `send_message` tells the client which one: the error frame carries the request's clientMessageId (B15).
 * Without it a client cannot match the error to a pending bubble, so the bubble stays "sending" forever.
 */
class ChatWebSocketHandlerSendErrorTest {

    private val mapper = JsonMapper.builder().build()
    private val sessionManager = WebSocketSessionManager()
    private val messageService = mockk<MessageService>()
    private val handler = ChatWebSocketHandler(
        mapper,
        mockk<AccessTokenAuthenticator>(),
        sessionManager,
        WebSocketBroadcasterAdapter(sessionManager, mapper),
        messageService,
        mockk<ChatRoomMemberRepository>(),
        mockk<ApplicationEventPublisher>(relaxed = true),
    )

    private class Client(val session: WebSocketSession, val frames: MutableList<JsonNode>)

    private fun connect(userId: String, vararg rooms: String): Client {
        val frames = mutableListOf<JsonNode>()
        val session = mockk<WebSocketSession>(relaxed = true)
        every { session.id } returns "s-$userId"
        every { session.isOpen } returns true
        every { session.sendMessage(any()) } answers {
            // add(), not +=: JsonNode is itself an Iterable<JsonNode>, so += would mean addAll.
            frames.add(mapper.readTree((firstArg<WebSocketMessage<*>>() as TextMessage).payload))
            Unit
        }
        sessionManager.register(userId, session)
        rooms.forEach { sessionManager.joinRoom(userId, it) }
        return Client(session, frames)
    }

    private fun Client.send(json: String) = handler.handleMessage(session, TextMessage(json))

    @Test
    fun `SEND_FAILED carries the clientMessageId of the failed send`() {
        val alice = connect("alice", "room-1")
        every { messageService.sendMessage(any(), any(), any(), any(), any(), any(), any()) } returns
            Either.Left(ChatError.NotRoomMember("alice", "room-1"))

        alice.send("""{"type":"send_message","data":{"roomId":"room-1","content":"hi","clientMessageId":"c-1"}}""")

        val error = alice.frames.single()
        assertEquals("error", error.get("type").asText())
        assertEquals("SEND_FAILED", error.get("data").get("code").asText())
        assertEquals("c-1", error.get("data").get("clientMessageId").asText())
    }

    @Test
    fun `INVALID_DATA carries the clientMessageId when the request had one`() {
        val alice = connect("alice", "room-1")

        alice.send("""{"type":"send_message","data":{"roomId":"room-1","clientMessageId":"c-2"}}""")

        val data = alice.frames.single().get("data")
        assertEquals("INVALID_DATA", data.get("code").asText())
        assertEquals("content is required", data.get("message").asText())
        assertEquals("c-2", data.get("clientMessageId").asText())
        verify(exactly = 0) { messageService.sendMessage(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an error for a request without a clientMessageId keeps the code and message shape`() {
        val alice = connect("alice", "room-1")

        alice.send("""{"type":"send_message","data":{"roomId":"room-1","content":"hi"}}""")

        val data = alice.frames.single().get("data")
        assertEquals("INVALID_DATA", data.get("code").asText())
        assertEquals("clientMessageId is required", data.get("message").asText())
        assertFalse(data.has("clientMessageId"))
    }
}
