package com.geekchat.server.websocket.infrastructure

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.ExceptionWebSocketHandlerDecorator

/**
 * The session prints its address, and the address holds the access token. Spring wraps every handler in
 * ExceptionWebSocketHandlerDecorator, which logs the session when the handler throws, so the wrap is part of the test.
 * An Error passes that wrap and is logged with the session further out; here it would fail the test by escaping.
 */
@ExtendWith(OutputCaptureExtension::class)
class TokenFreeErrorLogDecoratorTest {

    private val sessionManager = WebSocketSessionManager()
    private val failing = mockk<WebSocketHandler> {
        every { afterConnectionEstablished(any()) } throws IllegalStateException("connect boom")
        every { handleMessage(any(), any()) } throws IllegalStateException("message boom")
        every { handleTransportError(any(), any()) } throws IllegalStateException("transport boom")
        every { afterConnectionClosed(any(), any()) } throws IllegalStateException("close boom")
    }
    private val handler = ExceptionWebSocketHandlerDecorator(TokenFreeErrorLogDecorator(failing, sessionManager))
    private val session = mockk<WebSocketSession>(relaxed = true) {
        every { id } returns "socket-1"
        every { isOpen } returns true
        every { this@mockk.toString() } returns "StandardWebSocketSession[id=socket-1, uri=ws://host/ws?token=SECRET]"
    }

    private fun assertLogged(output: CapturedOutput, cause: String) {
        assertFalse(output.all.contains("SECRET"), "the token is in the log:\n${output.all}")
        assertTrue(output.all.contains("socketId=socket-1") && output.all.contains(cause), "the failure is not logged:\n${output.all}")
    }

    @Test
    fun `a failure while connecting closes the session without logging its address`(output: CapturedOutput) {
        handler.afterConnectionEstablished(session)

        assertLogged(output, "connect boom")
        verify(exactly = 1) { session.close(CloseStatus.SERVER_ERROR) }
    }

    @Test
    fun `a failure on a message names the user and closes the session`(output: CapturedOutput) {
        sessionManager.register("user-1", session)

        handler.handleMessage(session, TextMessage("{}"))

        assertLogged(output, "message boom")
        assertTrue(output.all.contains("userId=user-1"), output.all)
        verify(exactly = 1) { session.close(CloseStatus.SERVER_ERROR) }
    }

    @Test
    fun `a failure on a transport error closes the session without logging its address`(output: CapturedOutput) {
        handler.handleTransportError(session, RuntimeException("reset"))

        assertLogged(output, "transport boom")
        verify(exactly = 1) { session.close(CloseStatus.SERVER_ERROR) }
    }

    @Test
    fun `a failure after the close is only logged, with the user the handler has already unregistered`(output: CapturedOutput) {
        sessionManager.register("user-1", session)
        every { failing.afterConnectionClosed(any(), any()) } answers {
            sessionManager.unregister(session)
            throw IllegalStateException("close boom")
        }

        handler.afterConnectionClosed(session, CloseStatus.NORMAL)

        assertLogged(output, "close boom")
        assertTrue(output.all.contains("userId=user-1"), output.all)
        verify(exactly = 0) { session.close(any()) }
    }

    @Test
    fun `an Error is handled like an exception`(output: CapturedOutput) {
        every { failing.handleMessage(any(), any()) } throws NoClassDefFoundError("missing class")
        every { failing.afterConnectionClosed(any(), any()) } throws NoClassDefFoundError("missing on close")

        handler.handleMessage(session, TextMessage("{}"))
        handler.afterConnectionClosed(session, CloseStatus.SERVER_ERROR)

        assertLogged(output, "missing class")
        assertLogged(output, "missing on close")
        verify(exactly = 1) { session.close(CloseStatus.SERVER_ERROR) }
    }

    @Test
    fun `a session that is already closed is not closed again`(output: CapturedOutput) {
        every { session.isOpen } returns false

        handler.handleMessage(session, TextMessage("{}"))

        assertLogged(output, "message boom")
        verify(exactly = 0) { session.close(any()) }
    }

    @Test
    fun `a session that cannot be closed does not hide the failure`(output: CapturedOutput) {
        every { session.close(any()) } throws IllegalStateException("already closing")

        handler.handleMessage(session, TextMessage("{}"))

        assertLogged(output, "message boom")
    }

    @Test
    fun `what the handler does not fail on passes through`(output: CapturedOutput) {
        val seen = mutableListOf<String>()
        every { failing.handleMessage(any(), any()) } answers { seen += (secondArg<Any>() as TextMessage).payload }

        handler.handleMessage(session, TextMessage("hello"))

        assertEquals(listOf("hello"), seen)
        assertFalse(output.all.contains("ws_handler_failed"), output.all)
        verify(exactly = 0) { session.close(any()) }
    }
}
