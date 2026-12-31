package com.geekchat.server.integration

import com.geekchat.server.websocket.infrastructure.WebSocketHeartbeat
import com.geekchat.server.websocket.infrastructure.WebSocketSessionManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.scheduling.config.FixedRateTask
import org.springframework.scheduling.config.ScheduledTaskHolder
import org.springframework.test.context.ActiveProfiles
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.TextWebSocketHandler
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * A real client answers the server's ping with a pong (the container does it, as browsers do), and the pong marks the
 * session alive, so the heartbeat keeps it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test", "dev")
class HeartbeatPongIntegrationTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired lateinit var objectMapper: ObjectMapper
    @Autowired lateinit var sessionManager: WebSocketSessionManager
    @Autowired lateinit var heartbeat: WebSocketHeartbeat
    @Autowired lateinit var scheduledTasks: List<ScheduledTaskHolder>

    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    private fun get(path: String, token: String? = null): String {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path"))
        if (token != null) request.header("Authorization", "Bearer $token")
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).body()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    @Test
    fun `the heartbeat is scheduled every 25 seconds`() {
        val intervals = scheduledTasks.flatMap { it.scheduledTasks }
            .filter { it.toString().contains("WebSocketHeartbeat.beat") }
            .map { (it.task as FixedRateTask).intervalDuration }

        assertEquals(listOf(Duration.ofMillis(WebSocketHeartbeat.PING_INTERVAL_MS)), intervals)
    }

    @Test
    fun `a pong answering the ping marks the session alive`() {
        val token = objectMapper.readTree(get("/auth/dev-login?name=Heartbeat")).get("accessToken").asText()
        val userId = objectMapper.readTree(get("/auth/me", token)).get("id").asText()
        val client = StandardWebSocketClient()
            .execute(object : TextWebSocketHandler() {}, WebSocketHttpHeaders(), URI("ws://localhost:$port/ws?token=$token"))
            .get(5, TimeUnit.SECONDS)
        try {
            await { sessionManager.getSessionsForUser(userId).size == 1 }
            val server = sessionManager.getSessionsForUser(userId).single()
            // Silent for 30 seconds: still inside the limit, so the heartbeat pings it.
            sessionManager.markSeen(server, System.currentTimeMillis() - 30_000)

            heartbeat.beat()

            await { sessionManager.silentFor(server, System.currentTimeMillis()) < 5_000 }
            val silentMs = sessionManager.silentFor(server, System.currentTimeMillis())
            assertTrue(silentMs < 5_000, "no pong recorded: silent for $silentMs ms")
            // silentFor is also 0 for a session that is gone, so check it is still registered.
            assertEquals(setOf(server), sessionManager.getSessionsForUser(userId))
            assertTrue(client.isOpen)
        } finally {
            client.close()
        }
    }
}
