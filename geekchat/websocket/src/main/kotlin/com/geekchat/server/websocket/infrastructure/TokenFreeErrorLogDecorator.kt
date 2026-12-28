package com.geekchat.server.websocket.infrastructure

import org.slf4j.LoggerFactory
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.WebSocketMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.WebSocketHandlerDecorator

/**
 * Logs what the handler throws and closes the session with 1011, as Spring does, but without the access token.
 *
 * Spring logs the session itself, and a session prints its address, which carries our token in the query
 * (`/ws?token=...`). It does so for an Exception (ExceptionWebSocketHandlerDecorator) and for an Error
 * (StandardWebSocketHandlerAdapter), so both are handled here and neither gets there.
 */
class TokenFreeErrorLogDecorator(
    delegate: WebSocketHandler,
    private val sessionManager: WebSocketSessionManager,
) : WebSocketHandlerDecorator(delegate) {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun afterConnectionEstablished(session: WebSocketSession) =
        closeOnFailure(session, "connect") { delegate.afterConnectionEstablished(session) }

    override fun handleMessage(session: WebSocketSession, message: WebSocketMessage<*>) =
        closeOnFailure(session, "message") { delegate.handleMessage(session, message) }

    override fun handleTransportError(session: WebSocketSession, exception: Throwable) =
        closeOnFailure(session, "transport_error") { delegate.handleTransportError(session, exception) }

    override fun afterConnectionClosed(session: WebSocketSession, closeStatus: CloseStatus) {
        val userId = sessionManager.getUserId(session) // the handler unregisters the session first
        try {
            delegate.afterConnectionClosed(session, closeStatus)
        } catch (e: Throwable) {
            logFailure(session, "closed", userId, e)
        }
    }

    private inline fun closeOnFailure(session: WebSocketSession, phase: String, handle: () -> Unit) {
        try {
            handle()
        } catch (e: Throwable) {
            logFailure(session, phase, sessionManager.getUserId(session), e)
            if (session.isOpen) runCatching { session.close(CloseStatus.SERVER_ERROR) }
        }
    }

    private fun logFailure(session: WebSocketSession, phase: String, userId: String?, e: Throwable) =
        log.error("ws_handler_failed phase={} userId={} socketId={}", phase, userId ?: "-", session.id, e)
}
