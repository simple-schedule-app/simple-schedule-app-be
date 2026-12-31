package com.geekchat.server.websocket.infrastructure

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.PingMessage
import org.springframework.web.socket.WebSocketSession
import java.util.concurrent.CountDownLatch

/**
 * The server pings every open session and closes one that has been silent too long: without it a dropped
 * connection looks open until a send to it fails. Browsers answer pings with pongs on their own.
 */
class WebSocketHeartbeatTest {

    private val sessionManager = WebSocketSessionManager()
    private val heartbeat = WebSocketHeartbeat(sessionManager).apply { launch = { it.run() } }

    private fun session(id: String): WebSocketSession = mockk<WebSocketSession>(relaxed = true).also {
        every { it.id } returns id
        every { it.isOpen } returns true
    }

    @Test
    fun `every open session gets a ping`() {
        val a = session("a")
        val b = session("b")
        sessionManager.register("u1", a)
        sessionManager.register("u2", b)

        heartbeat.beatAt(System.currentTimeMillis())

        verify { a.sendMessage(match { it is PingMessage }) }
        verify { b.sendMessage(match { it is PingMessage }) }
    }

    @Test
    fun `a session silent past the limit is closed instead of pinged`() {
        val silent = session("silent")
        sessionManager.register("u1", silent)

        heartbeat.beatAt(System.currentTimeMillis() + WebSocketHeartbeat.SILENCE_LIMIT_MS + 1_000)

        verify { silent.close(CloseStatus.SESSION_NOT_RELIABLE) }
        verify(exactly = 0) { silent.sendMessage(any()) }
    }

    @Test
    fun `a session that answered recently stays open and is pinged`() {
        val active = session("active")
        sessionManager.register("u1", active)
        val later = System.currentTimeMillis() + WebSocketHeartbeat.SILENCE_LIMIT_MS + 1_000
        sessionManager.markSeen(active, later - 1_000)

        heartbeat.beatAt(later)

        verify(exactly = 0) { active.close(any()) }
        verify { active.sendMessage(match { it is PingMessage }) }
    }

    @Test
    fun `after the server itself was stopped, sessions are pinged instead of closed, then judged as usual`() {
        val healthy = session("healthy")
        sessionManager.register("u1", healthy)
        val start = System.currentTimeMillis()
        heartbeat.beatAt(start)

        val wokeUp = start + 10 * 60_000
        heartbeat.beatAt(wokeUp)

        verify(exactly = 0) { healthy.close(any()) }
        verify(exactly = 2) { healthy.sendMessage(match { it is PingMessage }) }

        // No pong after waking up: silence counts again from there.
        listOf(25_000L, 50_000L, 75_000L).forEach { heartbeat.beatAt(wokeUp + it) }
        verify(exactly = 1) { healthy.close(CloseStatus.SESSION_NOT_RELIABLE) }
    }

    @Test
    fun `a pong that arrives while the close waits for the send lock saves the session`() {
        val slow = session("slow")
        sessionManager.register("u1", slow)
        val now = System.currentTimeMillis() + WebSocketHeartbeat.SILENCE_LIMIT_MS + 1_000
        val lockHeld = CountDownLatch(1)
        val release = CountDownLatch(1)
        val sender = Thread { sessionManager.withSendLock(slow) { lockHeld.countDown(); release.await() } }.apply { start() }
        lockHeld.await()

        lateinit var closer: Thread
        heartbeat.launch = { closer = Thread(it).apply { start() } }
        heartbeat.beatAt(now)
        while (closer.state != Thread.State.WAITING) Thread.sleep(5) // parked on the send lock
        sessionManager.markSeen(slow, now)
        release.countDown()
        sender.join()
        closer.join()

        verify(exactly = 0) { slow.close(any()) }
    }

    @Test
    fun `a session that was unregistered is neither pinged nor closed, and a late pong does not bring it back`() {
        val gone = session("gone")
        sessionManager.register("u1", gone)
        sessionManager.unregister(gone)
        sessionManager.markSeen(gone, 1L)

        val later = System.currentTimeMillis() + WebSocketHeartbeat.SILENCE_LIMIT_MS + 1_000
        heartbeat.beatAt(later)

        assertEquals(0L, sessionManager.silentFor(gone, later))
        verify(exactly = 0) { gone.sendMessage(any()) }
        verify(exactly = 0) { gone.close(any()) }
    }
}
