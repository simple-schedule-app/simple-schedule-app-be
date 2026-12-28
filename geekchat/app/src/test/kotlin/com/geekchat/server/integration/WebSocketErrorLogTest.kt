package com.geekchat.server.integration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** An error on a real connection is logged with who it hit, but without the access token in the connection's address. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test", "dev")
@ExtendWith(OutputCaptureExtension::class)
class WebSocketErrorLogTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired lateinit var objectMapper: ObjectMapper

    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    private fun call(path: String, token: String? = null, body: String? = null): JsonNode {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path"))
        if (token != null) request.header("Authorization", "Bearer $token")
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        }
        return objectMapper.readTree(http.send(request.build(), HttpResponse.BodyHandlers.ofString()).body())
    }

    @Test
    fun `a failed save closes the connection and does not log the token`(output: CapturedOutput) {
        val token = call("/auth/dev-login?name=LogA").get("accessToken").asText()
        val userId = call("/auth/me", token).get("id").asText()
        val other = call("/auth/me", call("/auth/dev-login?name=LogB").get("accessToken").asText()).get("id").asText()
        val roomId = call("/api/rooms", token, """{"memberIds":["$other"]}""").get("id").asText()
        val closed = CompletableFuture<CloseStatus>()
        val session = StandardWebSocketClient().execute(
            object : TextWebSocketHandler() {
                override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
                    closed.complete(status)
                }
            },
            WebSocketHttpHeaders(), URI("ws://localhost:$port/ws?token=$token"),
        ).get(5, TimeUnit.SECONDS)

        // client_message_id is varchar(255): the insert fails when the transaction commits, outside the handler's own
        // checks. If its length is ever validated, the connection stays open: use another failure here then.
        session.sendMessage(
            TextMessage("""{"type":"send_message","data":{"roomId":"$roomId","content":"hi","clientMessageId":"${"x".repeat(300)}"}}"""),
        )

        assertEquals(CloseStatus.SERVER_ERROR.code, closed.get(5, TimeUnit.SECONDS).code)
        assertFalse(output.all.contains(token), "the token is in the log")
        assertTrue(
            output.all.lines().any { "ERROR" in it && "ws_handler_failed" in it && "userId=$userId" in it },
            "the failure is not logged with the user:\n${output.all.takeLast(3_000)}",
        )
    }
}
