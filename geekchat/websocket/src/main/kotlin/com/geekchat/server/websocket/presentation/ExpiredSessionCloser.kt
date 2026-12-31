package com.geekchat.server.websocket.presentation

import com.geekchat.server.websocket.infrastructure.WebSocketBroadcasterAdapter
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.ObjectMapper
import java.time.Instant

/**
 * Closes a session once the token it was opened with has expired. The token is checked only when connecting, so without
 * this a session would go on for as long as the client keeps it open.
 *
 * The client gets the same `TOKEN_EXPIRED` frame as when it connects with an expired token.
 */
@Component
class ExpiredSessionCloser(
    private val sessionManager: WebSocketSessionManager,
    private val broadcaster: WebSocketBroadcasterAdapter,
    private val objectMapper: ObjectMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // One virtual thread per session, as in WebSocketHeartbeat: one stuck client must not hold up the others.
    internal var launch: (Runnable) -> Unit = { Thread.startVirtualThread(it) }

    @Scheduled(fixedRate = CHECK_INTERVAL_MS)
    fun closeExpired() = closeExpiredAt(Instant.now())

    internal fun closeExpiredAt(now: Instant) =
        sessionManager.expiredSessions(now).forEach { session -> launch(Runnable { close(session) }) }

    // All under one lock: while another send is stuck, each check adds a thread that waits here, and only the first of
    // them may tell the client. The rest find the session closed.
    private fun close(session: WebSocketSession) {
        runCatching {
            sessionManager.withSendLock(session) {
                log.info("ws_token_expired socketId={} userId={}", session.id, sessionManager.getUserId(session) ?: "-")
                val frame = WsOutMessage("error", mapOf("code" to "TOKEN_EXPIRED", "message" to "Token expired"))
                broadcaster.sendSafe(session, TextMessage(objectMapper.writeValueAsString(frame)))
                session.close(CloseStatus.POLICY_VIOLATION)
            }
        }.onFailure { log.debug("ws_token_expired_close_failed socketId={} error={}", session.id, it.message) }
    }

    companion object {
        /** A session outlives its token by about this at most, unless a send to it is stuck. */
        const val CHECK_INTERVAL_MS = 10_000L
    }
}
