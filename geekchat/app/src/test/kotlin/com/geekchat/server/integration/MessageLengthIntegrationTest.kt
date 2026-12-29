package com.geekchat.server.integration

import com.geekchat.server.chat.domain.model.Message
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.web.socket.CloseStatus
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A message that is too long gets an error frame naming it, on a connection that stays open. Before, Tomcat's default
 * frame limit (8,192 characters) closed the connection first, without saying which message failed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test", "dev")
class MessageLengthIntegrationTest {

    @LocalServerPort
    var port: Int = 0

    @Value("\${server.servlet.context-parameters[org.apache.tomcat.websocket.textBufferSize]}")
    var frameLimit: Int = 0

    @Autowired lateinit var objectMapper: ObjectMapper

    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    private class Client(val session: WebSocketSession, val frames: LinkedBlockingQueue<String>, val closed: CompletableFuture<CloseStatus>)

    private fun call(path: String, token: String? = null, body: String? = null): JsonNode {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path"))
        if (token != null) request.header("Authorization", "Bearer $token")
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        }
        return objectMapper.readTree(http.send(request.build(), HttpResponse.BodyHandlers.ofString()).body())
    }

    private fun login(name: String): Pair<String, String> {
        val token = call("/auth/dev-login?name=$name").get("accessToken").asText()
        return token to call("/auth/me", token).get("id").asText()
    }

    /** Connects a new user who is in a room with someone else; returns the client and the room id. */
    private fun connectInRoom(name: String): Pair<Client, String> {
        val (token, _) = login(name)
        val (_, other) = login("${name}Peer")
        val roomId = call("/api/rooms", token, """{"memberIds":["$other"]}""").get("id").asText()

        val frames = LinkedBlockingQueue<String>()
        val closed = CompletableFuture<CloseStatus>()
        val handler = object : TextWebSocketHandler() {
            override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
                frames += message.payload
            }

            override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
                closed.complete(status)
            }
        }
        val session = StandardWebSocketClient()
            .execute(handler, WebSocketHttpHeaders(), URI("ws://localhost:$port/ws?token=$token"))
            .get(5, TimeUnit.SECONDS)
        session.textMessageSizeLimit = 1 shl 20 // what this client accepts; the server's limit is what is tested
        return Client(session, frames, closed) to roomId
    }

    /** [content] is put between quotes as it is, so a test decides how it is escaped. */
    private fun frame(roomId: String, clientMessageId: String, content: String) =
        """{"type":"send_message","data":{"roomId":"$roomId","clientMessageId":"$clientMessageId","content":"$content"}}"""

    /** The answer to [clientMessageId]: its ack or its error, skipping the broadcast of the sender's own message. */
    private fun Client.answerTo(clientMessageId: String): JsonNode? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            val text = frames.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return null
            val node = objectMapper.readTree(text)
            if (node.get("data").get("clientMessageId")?.asText() == clientMessageId && node.get("type").asText() != "new_message") return node
        }
    }

    private fun Client.send(roomId: String, content: String): JsonNode? {
        val id = UUID.randomUUID().toString()
        session.sendMessage(TextMessage(frame(roomId, id, content)))
        return answerTo(id)
    }

    @Test
    fun `too long content gets an error with its clientMessageId and the connection stays usable`() {
        val (client, roomId) = connectInRoom("LenOver")

        for (length in listOf(Message.MAX_CONTENT_LENGTH + 1, 20_000)) {
            val error = client.send(roomId, "가".repeat(length))
            assertEquals("error", error?.get("type")?.asText(), "$length: closed ${client.closed.getNow(null)}")
            assertEquals("SEND_FAILED", error?.get("data")?.get("code")?.asText())
            assertEquals(
                "Message too long (max ${Message.MAX_CONTENT_LENGTH})",
                error?.get("data")?.get("message")?.asText(),
            )
        }

        assertEquals("message_ack", client.send(roomId, "hello")?.get("type")?.asText())
        assertTrue(client.session.isOpen)
        client.session.close()
    }

    @Test
    fun `content of the limit is accepted even if every character is escaped to six`() {
        val (client, roomId) = connectInRoom("LenEscaped")

        val answer = client.send(roomId, "\\u003c".repeat(Message.MAX_CONTENT_LENGTH))

        assertEquals("message_ack", answer?.get("type")?.asText(), "closed: ${client.closed.getNow(null)}")
        client.session.close()
    }

    @Test
    fun `a text past the server's limit still closes the connection with 1009 and no answer`() {
        val (client, roomId) = connectInRoom("LenFrame")
        assertEquals("connected", client.frames.poll(5, TimeUnit.SECONDS)?.let { objectMapper.readTree(it).get("type").asText() })

        client.session.sendMessage(TextMessage(frame(roomId, "cid", "a".repeat(frameLimit + 1))))

        assertEquals(CloseStatus.TOO_BIG_TO_PROCESS.code, client.closed.get(5, TimeUnit.SECONDS).code)
        assertTrue(client.frames.isEmpty(), "answered: ${client.frames}")
    }
}
