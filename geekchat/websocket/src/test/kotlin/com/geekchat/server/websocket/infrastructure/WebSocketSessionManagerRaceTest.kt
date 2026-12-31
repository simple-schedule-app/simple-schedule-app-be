package com.geekchat.server.websocket.infrastructure

import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager.RegistrationResult
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.web.socket.WebSocketSession
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * A reconnect often overlaps with the close of the old connection. If the old session is unregistered while the
 * new one is being registered, the new one must still be found: a session missing from the user's set stays open
 * but gets no messages and no pings.
 */
class WebSocketSessionManagerRaceTest {

    private val manager = WebSocketSessionManager()

    private fun session(id: String): WebSocketSession = mockk<WebSocketSession>(relaxed = true).also {
        every { it.id } returns id
        every { it.isOpen } returns true
    }

    private fun waitOutConnectionInterval() = Thread.sleep(WebSocketSessionManager.MIN_CONNECTION_INTERVAL_MS + 100)

    @Test
    fun `a session registered while the user's last one is unregistered can still be reached`() {
        val old = session("old")
        assertEquals(RegistrationResult.Success, manager.register("u1", old))
        waitOutConnectionInterval()

        // register() reads the id after it has looked up the user's sessions, so the old session leaves in between.
        val leaving = thread(start = false) { manager.unregister(old) }
        val left = AtomicBoolean()
        val new = session("new")
        every { new.id } answers {
            if (left.compareAndSet(false, true)) {
                leaving.start()
                leaving.join(300) // unregister() may have to wait for register(), so do not wait for it forever
            }
            "new"
        }

        assertEquals(RegistrationResult.Success, manager.register("u1", new))
        leaving.join(5_000)
        manager.joinRoom("u1", "room")

        assertEquals(setOf(new), manager.getSessionsForUser("u1"))
        assertEquals(setOf(new), manager.getSessionsForRoom("room"))
        assertEquals(listOf(new), manager.allSessions())
    }

    @Test
    fun `no session is lost when many users reconnect at once`() {
        val users = (1..2_000).map { Triple("user-$it", session("old-$it"), session("new-$it")) }
        users.forEach { (user, old, _) -> manager.register(user, old) }
        waitOutConnectionInterval()

        val barrier = CyclicBarrier(2)
        val leaving = thread {
            users.forEach { (_, old, _) ->
                barrier.await(10, TimeUnit.SECONDS)
                manager.unregister(old)
            }
        }
        users.forEach { (user, _, new) ->
            barrier.await(10, TimeUnit.SECONDS)
            manager.register(user, new)
        }
        leaving.join(10_000)

        val lost = users.filter { (user, _, new) -> manager.getSessionsForUser(user) != setOf(new) }.map { it.first }
        assertEquals(emptyList<String>(), lost)
        assertEquals(users.size, manager.allSessions().size)
    }

    @Test
    fun `the last session leaving forgets the user's rooms, an earlier one does not`() {
        val first = session("first")
        manager.register("u1", first)
        waitOutConnectionInterval()
        val second = session("second")
        manager.register("u1", second)
        manager.joinRoom("u1", "room")

        manager.unregister(first)
        assertEquals(setOf("room"), manager.getUserRooms("u1"))
        assertEquals(setOf(second), manager.getSessionsForRoom("room"))

        manager.unregister(second)
        assertEquals(emptySet<String>(), manager.getUserRooms("u1"))
        assertEquals(0, manager.getTotalConnections())
    }
}
