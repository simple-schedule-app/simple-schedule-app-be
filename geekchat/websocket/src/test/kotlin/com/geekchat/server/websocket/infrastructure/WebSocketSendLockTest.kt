package com.geekchat.server.websocket.infrastructure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketExtension
import org.springframework.web.socket.WebSocketMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.net.URI
import java.security.Principal
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sends to one WebSocket session must be serialized (Tomcat rejects concurrent sends on a session),
 * and that serialization must not pin virtual-thread carriers.
 *
 * Tomcat 11's blocking write waits with Object.wait() inside its own monitor
 * (NioEndpoint.NioSocketWrapper.doWrite). With the old `synchronized(session)` send, senders queued
 * behind one stuck write each pinned a carrier on JDK 21 until none was left: the first test failed
 * against that version with carriers=8, sender states {BLOCKED=7, WAITING=1, RUNNABLE=4}.
 */
class WebSocketSendLockTest {

    private val sessionManager = WebSocketSessionManager()
    private val adapter = WebSocketBroadcasterAdapter(sessionManager, JsonMapper.builder().build())

    @Test
    fun `sends queued behind a stuck session leave carriers for other virtual threads`() {
        val stuck = FakeSession("stuck", blockUntilReleased = true)
        sessionManager.register("u1", stuck)
        sessionManager.joinRoom("u1", "room")
        val carriers = Runtime.getRuntime().availableProcessors()
        val senders = (1..carriers + 4).map { n ->
            Thread.ofVirtual().start { adapter.broadcastToRoom("room", mapOf("n" to n)) }
        }
        try {
            assertTrue(stuck.entered.await(5, TimeUnit.SECONDS), "the first send never reached the session")
            // Let the other senders queue up: BLOCKED on a monitor, or WAITING on a lock.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (senders.count { it.state == Thread.State.BLOCKED || it.state == Thread.State.WAITING } < carriers &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(10)
            }
            val probe = CountDownLatch(1)
            Thread.ofVirtual().start { probe.countDown() }
            val ran = probe.await(2, TimeUnit.SECONDS)
            val states = senders.groupingBy { it.state }.eachCount()
            assertTrue(ran, "an unrelated virtual thread did not run within 2s (carriers=$carriers, sender states=$states)")
        } finally {
            stuck.release()
            senders.forEach { it.join(Duration.ofSeconds(10)) }
        }
    }

    @Test
    fun `concurrent sends to one session never overlap and all arrive`() {
        val session = FakeSession("s1", blockUntilReleased = false)
        sessionManager.register("u1", session)
        sessionManager.joinRoom("u1", "room")
        val count = 200
        val senders = (1..count).map { n ->
            Thread.ofVirtual().start { adapter.broadcastToRoom("room", mapOf("n" to n)) }
        }
        senders.forEach { assertTrue(it.join(Duration.ofSeconds(10)), "a sender did not finish") }
        assertEquals(0, session.overlaps.get(), "two sends ran on the same session at once")
        assertEquals(count, session.sent.size)
    }

    @Test
    fun `a closed session leaves no send lock behind`() {
        val session = FakeSession("s1", blockUntilReleased = false)
        sessionManager.register("u1", session)
        adapter.sendSafe(session, TextMessage("""{"type":"first"}"""))
        assertEquals(1, sessionManager.sendLockCount())

        session.open = false
        sessionManager.unregister(session)
        assertEquals(0, sessionManager.sendLockCount())

        // A sender that raced the close must not re-create a lock that nothing removes.
        adapter.sendSafe(session, TextMessage("""{"type":"late"}"""))
        assertEquals(0, sessionManager.sendLockCount())
        assertEquals(listOf("""{"type":"first"}"""), session.sent)
    }
}

/** Minimal session. `blockUntilReleased` makes the first send hang the way Tomcat's blocked write does. */
private class FakeSession(
    private val sessionId: String,
    private val blockUntilReleased: Boolean,
) : WebSocketSession {
    val entered = CountDownLatch(1)
    val sent = CopyOnWriteArrayList<String>()
    val overlaps = AtomicInteger()
    @Volatile var open = true
    private val inFlight = AtomicInteger()
    private val monitor = Object()
    @Volatile private var released = false
    private val attributes = ConcurrentHashMap<String, Any>()

    override fun sendMessage(message: WebSocketMessage<*>) {
        if (inFlight.incrementAndGet() > 1) overlaps.incrementAndGet()
        try {
            entered.countDown()
            if (blockUntilReleased) {
                // Same shape as Tomcat's blocked write: Object.wait() inside its own monitor.
                synchronized(monitor) { while (!released) monitor.wait() }
            } else {
                Thread.yield()
            }
            sent.add((message as TextMessage).payload)
        } finally {
            inFlight.decrementAndGet()
        }
    }

    fun release() {
        synchronized(monitor) {
            released = true
            monitor.notifyAll()
        }
    }

    override fun getId(): String = sessionId
    override fun isOpen(): Boolean = open
    override fun getUri(): URI? = null
    override fun getHandshakeHeaders(): HttpHeaders = HttpHeaders()
    override fun getAttributes(): MutableMap<String, Any> = attributes
    override fun getPrincipal(): Principal? = null
    override fun getLocalAddress(): InetSocketAddress? = null
    override fun getRemoteAddress(): InetSocketAddress? = null
    override fun getAcceptedProtocol(): String? = null
    override fun setTextMessageSizeLimit(messageSizeLimit: Int) {}
    override fun getTextMessageSizeLimit(): Int = 0
    override fun setBinaryMessageSizeLimit(messageSizeLimit: Int) {}
    override fun getBinaryMessageSizeLimit(): Int = 0
    override fun getExtensions(): List<WebSocketExtension> = emptyList()
    override fun close() {}
    override fun close(status: CloseStatus) {}
}
