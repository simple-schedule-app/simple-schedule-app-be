package com.geekchat.server.websocket.infrastructure

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.PingMessage
import org.springframework.web.socket.WebSocketSession

/**
 * Pings every open session and closes one that has been silent too long. Without it a connection whose network
 * dropped looks open until a send to it fails, and a quiet conversation is cut by whatever idle limit sits in
 * front of us (nginx waits an hour; Cloudflare's edge limit is undocumented).
 *
 * Only a pong counts as alive: every WebSocket client must answer a ping with one (RFC 6455 5.5.2), and browsers and
 * OkHttp do it on their own, so clients need no change.
 */
@Component
class WebSocketHeartbeat(
    private val sessionManager: WebSocketSessionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // One virtual thread per session: a send or close to a dead peer can block until Tomcat's send timeout, and it
    // must not hold up the others. Tests swap in a synchronous launcher.
    internal var launch: (Runnable) -> Unit = { Thread.startVirtualThread(it) }

    @Volatile
    private var lastBeatAt: Long? = null

    companion object {
        const val PING_INTERVAL_MS = 25_000L
        const val SILENCE_LIMIT_MS = 60_000L // two missed pings plus margin
    }

    @Scheduled(fixedRate = PING_INTERVAL_MS)
    fun beat() = beatAt(System.currentTimeMillis())

    internal fun beatAt(now: Long) {
        val sessions = sessionManager.allSessions()
        val previous = lastBeatAt
        lastBeatAt = now
        // We were stopped (or the clock jumped): that silence is ours, not the clients'. Without this, waking up
        // would close every session at once and they would all reconnect together.
        if (previous != null && now - previous > 2 * PING_INTERVAL_MS) sessions.forEach { sessionManager.markSeen(it, now) }

        sessions.forEach { session ->
            launch(Runnable { if (isSilent(session, now)) close(session, now) else ping(session) })
        }
    }

    private fun isSilent(session: WebSocketSession, now: Long) = sessionManager.silentFor(session, now) > SILENCE_LIMIT_MS

    private fun ping(session: WebSocketSession) {
        runCatching { sessionManager.withSendLock(session) { session.sendMessage(PingMessage()) } }
            .onFailure { log.debug("ws_ping_failed socketId={} error={}", session.id, it.message) }
    }

    private fun close(session: WebSocketSession, now: Long) {
        runCatching {
            sessionManager.withSendLock(session) {
                // Checked again under the lock: waiting for a stuck send can take seconds, and a pong may have come.
                if (isSilent(session, now)) {
                    log.info(
                        "ws_heartbeat_closed socketId={} userId={} silentMs={}",
                        session.id, sessionManager.getUserId(session) ?: "-", sessionManager.silentFor(session, now),
                    )
                    session.close(CloseStatus.SESSION_NOT_RELIABLE)
                }
            }
        }.onFailure { log.debug("ws_heartbeat_close_failed socketId={} error={}", session.id, it.message) }
    }
}
