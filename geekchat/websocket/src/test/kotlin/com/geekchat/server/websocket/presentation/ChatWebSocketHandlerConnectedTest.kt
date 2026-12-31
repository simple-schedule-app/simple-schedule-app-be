package com.geekchat.server.websocket.presentation

import com.geekchat.server.auth.infrastructure.security.AccessTokenAuthenticator
import com.geekchat.server.auth.infrastructure.security.AuthenticatedUser
import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.websocket.infrastructure.WebSocketBroadcasterAdapter
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.time.Instant

/**
 * The `connected` frame means "from now on you get every message of your rooms": a client that refetches over REST
 * when it arrives misses nothing. Sent before the session is in its rooms, that promise would be false.
 */
class ChatWebSocketHandlerConnectedTest {

    private val mapper = JsonMapper.builder().build()
    private val sessionManager = WebSocketSessionManager()
    private val authenticator = mockk<AccessTokenAuthenticator>()
    private val members = mockk<ChatRoomMemberRepository>()
    private val handler = handler(sessionManager)

    private fun handler(sessions: WebSocketSessionManager) = ChatWebSocketHandler(
        mapper,
        authenticator,
        sessions,
        WebSocketBroadcasterAdapter(sessions, mapper),
        mockk<MessageService>(),
        members,
        mockk<ApplicationEventPublisher>(relaxed = true),
    )

    /** A frame the client received, and the rooms whose messages would have reached this session at that moment. */
    private data class Received(val frame: JsonNode, val rooms: Set<String>)

    private val received = mutableListOf<Received>()

    private fun session(query: String? = "token=t"): WebSocketSession {
        val session = mockk<WebSocketSession>(relaxed = true)
        every { session.id } returns "s-alice"
        every { session.isOpen } returns true
        every { session.uri } returns URI("ws://localhost/ws" + (query?.let { "?$it" } ?: ""))
        every { session.sendMessage(any()) } answers {
            val frame = mapper.readTree((firstArg<WebSocketMessage<*>>() as TextMessage).payload)
            received += Received(frame, ROOMS.filter { session in sessionManager.getSessionsForRoom(it) }.toSet())
        }
        return session
    }

    private fun accept() {
        every { authenticator.authenticate("t") } returns Either.Right(AuthenticatedUser("alice", "USER", expiresAt = Instant.MAX))
        every { members.findAllByUserId("alice") } returns ROOMS.map { ChatRoomMember("m-$it", "alice", it) }
    }

    private fun types() = received.map { it.frame.get("type").asText() }

    @Test
    fun `a connection is told it is ready once, after it is in all of its rooms`() {
        accept()

        handler.afterConnectionEstablished(session())

        assertEquals(listOf(Received(mapper.readTree("""{"type":"connected","data":{}}"""), ROOMS)), received)
    }

    // Told on every device, each reconnect of one would make all the others refetch.
    @Test
    fun `the user's other connections are not told`() {
        accept()
        val other = mockk<WebSocketSession>(relaxed = true) {
            every { id } returns "s-other"
            every { isOpen } returns true
        }
        sessionManager.register("alice", other)
        Thread.sleep(WebSocketSessionManager.MIN_CONNECTION_INTERVAL_MS + 100)

        handler.afterConnectionEstablished(session())

        assertEquals(listOf("connected"), types())
        verify(exactly = 0) { other.sendMessage(any()) }
    }

    @Test
    fun `a user without rooms is told too`() {
        accept()
        every { members.findAllByUserId("alice") } returns emptyList()

        handler.afterConnectionEstablished(session())

        assertEquals(listOf("connected"), types())
    }

    @Test
    fun `a refused connection only gets its error`() {
        handler.afterConnectionEstablished(session(query = null))

        every { authenticator.authenticate("t") } returns Either.Left(ChatError.InvalidToken())
        handler.afterConnectionEstablished(session())

        accept()
        sessionManager.register("alice", mockk<WebSocketSession>(relaxed = true) { every { id } returns "s-just-now" })
        handler.afterConnectionEstablished(session())

        assertEquals(
            listOf("NO_TOKEN", "INVALID_TOKEN", "RATE_LIMITED"),
            received.map { it.frame.get("data").get("code")?.asText() },
        )
    }

    @Test
    fun `a connection over the limit only gets its error`() {
        accept()
        val full = mockk<WebSocketSessionManager>(relaxed = true) {
            every { register(any(), any(), any()) } returns WebSocketSessionManager.RegistrationResult.MaxConnectionsExceeded
            every { withSendLock(any(), any()) } answers { secondArg<() -> Unit>()() }
        }

        handler(full).afterConnectionEstablished(session())

        assertEquals(listOf("MAX_CONNECTIONS"), received.map { it.frame.get("data").get("code")?.asText() })
    }

    // The exception reaches TokenFreeErrorLogDecorator, which closes the connection with 1011.
    @Test
    fun `a connection whose rooms could not be read is not told it is ready`() {
        accept()
        every { members.findAllByUserId("alice") } throws IllegalStateException("db down")

        assertThrows(IllegalStateException::class.java) { handler.afterConnectionEstablished(session()) }

        assertEquals(emptyList<String>(), types())
    }

    private companion object {
        val ROOMS = setOf("room-1", "room-2")
    }
}
