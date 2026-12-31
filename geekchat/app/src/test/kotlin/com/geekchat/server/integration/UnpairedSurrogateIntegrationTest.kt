package com.geekchat.server.integration

import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.TextWebSocketHandler
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Text cut in the middle of an emoji holds half a surrogate pair, which has no UTF-8 form. Tomcat fails to send it
 * and then refuses every later text on that connection, while pings still work, so nobody notices.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test", "dev")
class UnpairedSurrogateIntegrationTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired lateinit var objectMapper: ObjectMapper
    @Autowired lateinit var sessionManager: WebSocketSessionManager

    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    private class Client(val session: WebSocketSession, val frames: LinkedBlockingQueue<String>)

    private fun call(path: String, token: String? = null, body: String? = null): JsonNode {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path"))
        if (token != null) request.header("Authorization", "Bearer $token")
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        }
        return objectMapper.readTree(http.send(request.build(), HttpResponse.BodyHandlers.ofString()).body())
    }

    private fun connect(token: String): Client {
        val frames = LinkedBlockingQueue<String>()
        val handler = object : TextWebSocketHandler() {
            override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
                frames += message.payload
            }
        }
        val session = StandardWebSocketClient()
            .execute(handler, WebSocketHttpHeaders(), URI("ws://localhost:$port/ws?token=$token"))
            .get(5, TimeUnit.SECONDS)
        return Client(session, frames)
    }

    private fun Client.sendRaw(roomId: String, escapedContent: String) = session.sendMessage(
        TextMessage(
            """{"type":"send_message","data":{"roomId":"$roomId","clientMessageId":"${UUID.randomUUID()}","content":"$escapedContent"}}""",
        ),
    )

    /** The content of the next new_message, or null if none comes. */
    private fun Client.nextMessage(): String? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (true) {
            val text = frames.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return null
            val node = objectMapper.readTree(text)
            if (node.get("type").asText() == "new_message") return node.get("data").get("content").asText()
        }
    }

    /** The client is connected before the server has put it in its rooms, so wait for that before sending. */
    private fun awaitInRoom(roomId: String, sessions: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (sessionManager.getSessionsForRoom(roomId).size < sessions && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(sessions, sessionManager.getSessionsForRoom(roomId).size)
    }

    @Test
    fun `half an emoji is replaced, and the room keeps receiving`() {
        val aliceToken = call("/auth/dev-login?name=HalfA").get("accessToken").asText()
        val bobToken = call("/auth/dev-login?name=HalfB").get("accessToken").asText()
        val bobId = call("/auth/me", bobToken).get("id").asText()
        val roomId = call("/api/rooms", aliceToken, """{"memberIds":["$bobId"]}""").get("id").asText()
        val alice = connect(aliceToken)
        val bob = connect(bobToken)

        try {
            awaitInRoom(roomId, sessions = 2)

            alice.sendRaw(roomId, "hi \\ud83d\\ude00")
            assertEquals("hi 😀", bob.nextMessage())
            assertEquals("hi 😀", alice.nextMessage())

            alice.sendRaw(roomId, "cut \\ud83d")
            assertEquals("cut ?", bob.nextMessage())
            assertEquals("cut ?", alice.nextMessage())

            alice.sendRaw(roomId, "after")
            assertEquals("after", bob.nextMessage())
            assertEquals("after", alice.nextMessage())
        } finally {
            alice.session.close()
            bob.session.close()
        }
    }
}
