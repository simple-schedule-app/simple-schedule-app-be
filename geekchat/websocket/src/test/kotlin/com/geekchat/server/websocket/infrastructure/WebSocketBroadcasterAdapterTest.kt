package com.geekchat.server.websocket.infrastructure

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketMessage
import org.springframework.web.socket.WebSocketSession
import tools.jackson.databind.json.JsonMapper

/** Every text leaves through sendSafe, so that is where text without a UTF-8 form is made sendable. */
class WebSocketBroadcasterAdapterTest {

    private val adapter = WebSocketBroadcasterAdapter(WebSocketSessionManager(), JsonMapper.builder().build())

    private fun sent(payload: String): String {
        val message = slot<WebSocketMessage<*>>()
        val session = mockk<WebSocketSession>(relaxed = true)
        every { session.id } returns "s"
        every { session.isOpen } returns true
        every { session.sendMessage(capture(message)) } returns Unit

        adapter.sendSafe(session, TextMessage(payload))

        return (message.captured as TextMessage).payload
    }

    @Test
    fun `ordinary text and whole emoji are sent unchanged`() {
        val text = """{"content":"안녕 hello \n \" 😀 👨‍👩‍👧 🇰🇷"}"""

        assertEquals(text, sent(text))
    }

    @Test
    fun `each unpaired surrogate becomes a question mark and the rest stays`() {
        val high = 0xD83D.toChar()
        val low = 0xDE00.toChar()

        assertEquals("a?b", sent("a${high}b"))
        assertEquals("a?b", sent("a${low}b"))
        assertEquals("??", sent("$low$high"))
        assertEquals("?😀", sent("$high😀"))
    }
}
