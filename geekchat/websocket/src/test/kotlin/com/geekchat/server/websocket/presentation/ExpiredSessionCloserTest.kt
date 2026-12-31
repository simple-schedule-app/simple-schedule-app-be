package com.geekchat.server.websocket.presentation

import com.geekchat.server.websocket.infrastructure.WebSocketBroadcasterAdapter
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.time.Instant

class ExpiredSessionCloserTest {

    private val mapper = JsonMapper.builder().build()
    private val sessionManager = WebSocketSessionManager()
    private val closer = ExpiredSessionCloser(sessionManager, WebSocketBroadcasterAdapter(sessionManager, mapper), mapper)
        .apply { launch = { it.run() } }

    private val expiry = Instant.parse("2030-01-01T00:00:00Z")

    private fun connect(userId: String, expiresAt: Instant?): WebSocketSession {
        val session = mockk<WebSocketSession>(relaxed = true)
        every { session.id } returns "s-$userId"
        every { session.isOpen } returns true
        sessionManager.register(userId, session, expiresAt)
        return session
    }

    @Test
    fun `at the expiry the client is told why, then closed`() {
        val session = connect("u1", expiry)

        closer.closeExpiredAt(expiry)

        verifyOrder {
            session.sendMessage(
                match {
                    val frame = mapper.readTree((it as TextMessage).payload)
                    frame.get("type").asText() == "error" && frame.get("data").get("code").asText() == "TOKEN_EXPIRED"
                },
            )
            session.close(CloseStatus.POLICY_VIOLATION)
        }
    }

    @Test
    fun `a session whose token is still good, or has no limit, is left alone`() {
        val good = connect("u1", expiry)
        val unlimited = connect("u2", null)

        closer.closeExpiredAt(expiry.minusMillis(1))
        verify(exactly = 0) { good.sendMessage(any()) }
        verify(exactly = 0) { good.close(any()) }

        closer.closeExpiredAt(expiry.plusSeconds(1_000_000))
        verify(exactly = 0) { unlimited.sendMessage(any()) }
        verify(exactly = 0) { unlimited.close(any()) }
    }

    @Test
    fun `a client that is already gone does not keep the others open`() {
        val gone = connect("u1", expiry)
        every { gone.sendMessage(any()) } throws IOException("broken pipe")
        every { gone.close(any()) } throws IOException("broken pipe")
        val other = connect("u2", expiry)

        closer.closeExpiredAt(expiry)

        verify { other.close(CloseStatus.POLICY_VIOLATION) }
    }

    @Test
    fun `a client that is already closed is not told again`() {
        val session = connect("u1", expiry)
        every { session.close(any()) } answers { every { session.isOpen } returns false }

        closer.closeExpiredAt(expiry)
        closer.closeExpiredAt(expiry)

        verify(exactly = 1) { session.sendMessage(any()) }
        verify(exactly = 1) { session.close(any()) }
    }

    @Test
    fun `a session that has left is forgotten`() {
        val session = connect("u1", expiry)
        assertEquals(1, sessionManager.expiryCount())

        sessionManager.unregister(session)

        assertEquals(0, sessionManager.expiryCount())
    }
}
