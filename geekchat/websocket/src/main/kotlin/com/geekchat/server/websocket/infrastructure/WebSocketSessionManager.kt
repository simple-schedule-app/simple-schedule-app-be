package com.geekchat.server.websocket.infrastructure

import org.springframework.stereotype.Component
import org.springframework.web.socket.WebSocketSession
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class WebSocketSessionManager {

    private val userSessions = ConcurrentHashMap<String, MutableSet<WebSocketSession>>()
    private val sessionToUser = ConcurrentHashMap<String, String>()
    private val userRooms = ConcurrentHashMap<String, MutableSet<String>>()
    private val lastConnectionTime = ConcurrentHashMap<String, Long>()

    // One send lock per session, a ReentrantLock rather than synchronized(session): on JDK 21 a
    // virtual thread blocked on a monitor pins its carrier, so sends queued behind one stuck client
    // would take every carrier and stall the whole server (see WebSocketSendLockTest).
    private val sendLocks = ConcurrentHashMap<String, ReentrantLock>()

    // Last time each session showed it is alive (registered or answered a ping), epoch millis.
    private val lastSeen = ConcurrentHashMap<String, Long>()

    companion object {
        const val MAX_CONNECTIONS_PER_USER = 3
        const val MIN_CONNECTION_INTERVAL_MS = 2000L
    }

    fun register(userId: String, session: WebSocketSession): RegistrationResult {
        val now = System.currentTimeMillis()
        val lastTime = lastConnectionTime.get(userId)
        if (lastTime != null && (now - lastTime) < MIN_CONNECTION_INTERVAL_MS) {
            return RegistrationResult.RateLimited
        }

        val sessions = userSessions.computeIfAbsent(userId) {
            ConcurrentHashMap.newKeySet()
        }
        if (sessions.size >= MAX_CONNECTIONS_PER_USER) {
            return RegistrationResult.MaxConnectionsExceeded
        }

        lastSeen[session.id] = now
        sessions.add(session)
        sessionToUser[session.id] = userId
        lastConnectionTime[userId] = now
        return RegistrationResult.Success
    }

    fun markSeen(session: WebSocketSession, now: Long = System.currentTimeMillis()) {
        lastSeen.computeIfPresent(session.id) { _, _ -> now }
    }

    /** How long [session] has been silent at [now]; 0 for a session that is not registered (any more). */
    fun silentFor(session: WebSocketSession, now: Long): Long = now - (lastSeen[session.id] ?: now)

    // flatMap { it }, not { it.toList() }: toList() on a one-element set calls iterator().next(), which throws if
    // the session is unregistered at that moment.
    fun allSessions(): List<WebSocketSession> = userSessions.values.flatMap { it }

    fun unregister(session: WebSocketSession) {
        sendLocks.remove(session.id)
        lastSeen.remove(session.id)
        val userId = sessionToUser.remove(session.id) ?: return
        val sessions = userSessions[userId] ?: return
        sessions.remove(session)
        if (sessions.isEmpty()) {
            userSessions.remove(userId)
            userRooms.remove(userId)
        }
    }

    fun getUserId(session: WebSocketSession): String? = sessionToUser[session.id]

    /** Runs [send] under this session's send lock (Tomcat rejects overlapping sends); skips closed sessions. */
    fun withSendLock(session: WebSocketSession, send: () -> Unit) {
        val lock = sendLocks.computeIfAbsent(session.id) { ReentrantLock() }
        lock.withLock {
            if (session.isOpen) {
                send()
            } else {
                // A sender that raced unregister() re-created the entry. Value-conditional remove, so
                // a live session's lock is never dropped.
                sendLocks.remove(session.id, lock)
            }
        }
    }

    internal fun sendLockCount(): Int = sendLocks.size

    fun joinRoom(userId: String, roomId: String) {
        userRooms.computeIfAbsent(userId) { ConcurrentHashMap.newKeySet() }.add(roomId)
    }

    fun getUserRooms(userId: String): Set<String> = userRooms[userId] ?: emptySet()

    fun getSessionsForUser(userId: String): Set<WebSocketSession> =
        userSessions[userId]?.filter { it.isOpen }?.toSet() ?: emptySet()

    fun getSessionsForRoom(roomId: String, excludeUserId: String? = null): Set<WebSocketSession> {
        val result = mutableSetOf<WebSocketSession>()
        for ((userId, rooms) in userRooms) {
            if (userId == excludeUserId) continue
            if (rooms.contains(roomId)) {
                userSessions[userId]?.filter { it.isOpen }?.let { result.addAll(it) }
            }
        }
        return result
    }

    fun isUserOnline(userId: String): Boolean =
        userSessions[userId]?.any { it.isOpen } == true

    fun getTotalConnections(): Int = sessionToUser.size

    sealed class RegistrationResult {
        data object Success : RegistrationResult()
        data object RateLimited : RegistrationResult()
        data object MaxConnectionsExceeded : RegistrationResult()
    }
}
