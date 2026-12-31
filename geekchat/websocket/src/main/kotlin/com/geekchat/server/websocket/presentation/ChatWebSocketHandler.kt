package com.geekchat.server.websocket.presentation
import com.geekchat.server.websocket.domain.event.*

import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.common.error.Either
import com.geekchat.server.auth.infrastructure.security.AccessTokenAuthenticator
import com.geekchat.server.websocket.infrastructure.WebSocketBroadcasterAdapter
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.PongMessage
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.TextWebSocketHandler

@Component
class ChatWebSocketHandler(
    private val objectMapper: ObjectMapper,
    private val accessTokenAuthenticator: AccessTokenAuthenticator,
    private val sessionManager: WebSocketSessionManager,
    private val broadcaster: WebSocketBroadcasterAdapter,
    private val messageService: MessageService,
    private val chatRoomMemberRepository: ChatRoomMemberRepository,
    private val eventPublisher: ApplicationEventPublisher,
) : TextWebSocketHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    // ── Connection lifecycle ──

    override fun afterConnectionEstablished(session: WebSocketSession) {
        val token = extractToken(session)
        if (token == null) {
            sendError(session, "NO_TOKEN", "Token not provided")
            session.close(CloseStatus.POLICY_VIOLATION)
            return
        }

        val tokenResult = accessTokenAuthenticator.authenticate(token)
        if (tokenResult.isLeft) {
            val error = (tokenResult as Either.Left).value
            val code = when {
                error.message.contains("expired", ignoreCase = true) -> "TOKEN_EXPIRED"
                else -> "INVALID_TOKEN"
            }
            sendError(session, code, error.message)
            session.close(CloseStatus.POLICY_VIOLATION)
            return
        }
        val user = tokenResult.getOrNull()!!
        val userId = user.userId

        when (sessionManager.register(userId, session, user.expiresAt)) {
            WebSocketSessionManager.RegistrationResult.RateLimited -> {
                sendError(session, "RATE_LIMITED", "Reconnecting too fast")
                session.close(CloseStatus.POLICY_VIOLATION)
                return
            }
            WebSocketSessionManager.RegistrationResult.MaxConnectionsExceeded -> {
                sendError(session, "MAX_CONNECTIONS", "Max ${WebSocketSessionManager.MAX_CONNECTIONS_PER_USER} connections per user")
                session.close(CloseStatus.POLICY_VIOLATION)
                return
            }
            WebSocketSessionManager.RegistrationResult.Success -> {}
        }

        val members = chatRoomMemberRepository.findAllByUserId(userId)
        members.forEach { member -> sessionManager.joinRoom(userId, member.chatRoomId) }

        eventPublisher.publishEvent(UserConnected(userId, session.id))

        log.info(
            "ws_connected userId={} socketId={} roomCount={} totalConnections={}",
            userId, session.id, members.size, sessionManager.getTotalConnections(),
        )

        // Last: from here on the session gets every message of its rooms, so a client that refetches on this frame
        // misses nothing. An open socket does not mean that yet, the checks and the joins above come after it.
        sendToSession(session, WsOutMessage("connected", emptyMap<String, Any>()))
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        val userId = sessionManager.getUserId(session)
        sessionManager.unregister(session)

        if (userId != null) {
            eventPublisher.publishEvent(UserDisconnected(userId, session.id))
            log.info(
                "ws_disconnected userId={} socketId={} totalConnections={}",
                userId, session.id, sessionManager.getTotalConnections(),
            )
        }
    }

    // ── Message routing ──

    // The answer to WebSocketHeartbeat's ping: the client is still there.
    override fun handlePongMessage(session: WebSocketSession, message: PongMessage) {
        sessionManager.markSeen(session)
    }

    override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
        val userId = sessionManager.getUserId(session)
        if (userId == null) {
            sendError(session, "NOT_AUTHENTICATED", "Not authenticated")
            return
        }

        val node = try {
            objectMapper.readTree(message.payload)
        } catch (_: Exception) {
            sendError(session, "INVALID_FORMAT", "Invalid JSON")
            return
        }

        val type = node.get("type")?.asText()
        val data = node.get("data")

        when (type) {
            "send_message" -> handleSendMessage(session, userId, data)
            "typing_start" -> handleTypingStart(session, userId, data)
            "mark_read" -> handleMarkRead(session, userId, data)
            else -> sendError(session, "UNKNOWN_EVENT", "Unknown event type: $type")
        }
    }

    // ── Event handlers ──

    private fun handleSendMessage(session: WebSocketSession, userId: String, data: JsonNode?) {
        // Read first so every error below can echo it: the client matches a failed pending send by it.
        val clientMessageId = data?.get("clientMessageId")?.asText()
        val roomId = data?.get("roomId")?.asText()
            ?: return sendError(session, "INVALID_DATA", "roomId is required", clientMessageId)
        val content = data.get("content")?.asText()
            ?: return sendError(session, "INVALID_DATA", "content is required", clientMessageId)
        if (clientMessageId == null) return sendError(session, "INVALID_DATA", "clientMessageId is required")
        val ttlSeconds = data.get("ttlSeconds")?.asLong() ?: 0L
        val replyToMessageId = data.get("replyToMessageId")?.takeIf { !it.isNull }?.asText()
        val burnAfterRead = data.get("burnAfterRead")?.asBoolean() ?: false

        val startTime = System.currentTimeMillis()

        messageService.sendMessage(roomId, userId, content, clientMessageId, ttlSeconds, replyToMessageId, burnAfterRead).fold(
            onLeft = { error -> sendError(session, "SEND_FAILED", error.message, clientMessageId) },
            onRight = { msg ->
                sendToSession(
                    session,
                    WsOutMessage("message_ack", mapOf("clientMessageId" to clientMessageId, "serverId" to msg.id)),
                )
                log.info(
                    "message_handled roomId={} senderId={} messageId={} duration_ms={}",
                    roomId, userId, msg.id, System.currentTimeMillis() - startTime,
                )
            },
        )
    }

    private fun handleTypingStart(session: WebSocketSession, userId: String, data: JsonNode?) {
        val roomId = data?.get("roomId")?.asText() ?: return
        // Only members may show "typing" in a room. Without this any signed-in user could flash their userId
        // into any room by id. Same membership query as send_message; non-members are dropped silently like a
        // missing roomId, since typing is fire-and-forget.
        if (!chatRoomMemberRepository.existsByUserIdAndChatRoomId(userId, roomId)) return

        broadcaster.broadcastToRoom(
            roomId,
            WsOutMessage("typing_indicator", mapOf("roomId" to roomId, "userId" to userId)),
            excludeUserId = userId,
        )
    }

    private fun handleMarkRead(session: WebSocketSession, userId: String, data: JsonNode?) {
        val roomId = data?.get("roomId")?.asText() ?: return
        val lastReadMessageId = data.get("lastReadMessageId")?.asText() ?: return

        messageService.markAsRead(roomId, userId, lastReadMessageId)
    }

    // ── Helpers ──

    private fun extractToken(session: WebSocketSession): String? {
        val query = session.uri?.query ?: return null
        return query.split("&")
            .map { it.split("=", limit = 2) }
            .find { it[0] == "token" }
            ?.getOrNull(1)
    }

    private fun sendError(session: WebSocketSession, code: String, message: String, clientMessageId: String? = null) {
        val data = buildMap {
            put("code", code)
            put("message", message)
            if (clientMessageId != null) put("clientMessageId", clientMessageId)
        }
        sendToSession(session, WsOutMessage("error", data))
    }

    private fun sendToSession(session: WebSocketSession, message: Any) {
        broadcaster.sendSafe(session, TextMessage(objectMapper.writeValueAsString(message)))
    }
}

data class WsOutMessage(
    val type: String,
    val data: Any,
)
