package com.geekchat.server.websocket.presentation

import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.websocket.infrastructure.WebSocketBroadcasterAdapter
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.json.JsonMapper

/**
 * `typing_start`는 그 방의 멤버일 때만 방에 알린다 (전체 검토, typing 멤버십).
 *
 * 이전에는 roomId만 보고 방송했다. 로그인한 누구나 아무 방 ID로 그 방 사람들에게 "입력 중"을 띄울 수 있었고,
 * 표시에 자기 userId가 실리므로 남의 방에 존재를 드러내는 통로가 됐다.
 *
 * 핸들러를 직접 불러 확인한다. 소켓 둘을 붙인 통합 테스트는 세션 간 순서가 보장되지 않아 "방송 안 됨"을 확정하기 어렵다.
 */
class ChatWebSocketHandlerTypingTest {

    private val sessionManager = mockk<WebSocketSessionManager>()
    private val broadcaster = mockk<WebSocketBroadcasterAdapter>(relaxed = true)
    private val chatRoomMemberRepository = mockk<ChatRoomMemberRepository>()
    private val session = mockk<WebSocketSession>(relaxed = true)

    private val handler = ChatWebSocketHandler(
        objectMapper = JsonMapper.builder().build(),
        accessTokenAuthenticator = mockk(),
        sessionManager = sessionManager,
        broadcaster = broadcaster,
        messageService = mockk(),
        chatRoomMemberRepository = chatRoomMemberRepository,
        eventPublisher = mockk(relaxed = true),
    )

    @BeforeEach
    fun setUp() {
        every { sessionManager.getUserId(session) } returns "u1"
    }

    private fun typingStart(roomId: String) =
        TextMessage("""{"type":"typing_start","data":{"roomId":"$roomId"}}""")

    @Test
    fun `typing_start from a non-member is not broadcast`() {
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "r-other") } returns false

        handler.handleMessage(session, typingStart("r-other"))

        verify(exactly = 0) { broadcaster.broadcastToRoom(any(), any(), any()) }
    }

    @Test
    fun `typing_start from a member is broadcast to the room except the sender (positive control)`() {
        every { chatRoomMemberRepository.existsByUserIdAndChatRoomId("u1", "r1") } returns true

        handler.handleMessage(session, typingStart("r1"))

        verify(exactly = 1) {
            broadcaster.broadcastToRoom(
                "r1",
                WsOutMessage("typing_indicator", mapOf("roomId" to "r1", "userId" to "u1")),
                "u1",
            )
        }
    }
}
