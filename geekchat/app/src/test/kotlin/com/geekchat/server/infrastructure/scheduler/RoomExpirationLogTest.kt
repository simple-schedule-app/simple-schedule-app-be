package com.geekchat.server.infrastructure.scheduler

import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.infrastructure.scheduler.RoomExpirationScheduler
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Users name their rooms, so the name stays out of the log; the id is enough to find the room. */
@ExtendWith(OutputCaptureExtension::class)
class RoomExpirationLogTest {

    @Test
    fun `an expiring and an expired room are logged by id, not by name`(output: CapturedOutput) {
        fun room(id: String, expiresAt: Instant) =
            ChatRoom(id = id, type = ChatRoomType.GROUP, name = "Private plans", expiresAt = expiresAt)

        val now = Instant.now()
        val rooms = mockk<ChatRoomRepository>(relaxed = true) {
            every { findExpiringRoomsSoon(any(), any()) } returns listOf(room("soon", now.plus(5, ChronoUnit.MINUTES)))
            every { findExpiredRooms(any()) } returns listOf(room("over", now.minus(1, ChronoUnit.HOURS)))
        }

        RoomExpirationScheduler(rooms, mockk(relaxed = true), mockk(relaxed = true)).processExpiringRooms()

        assertTrue(output.all.contains("room_expiring_warning roomId=soon"), output.all)
        assertTrue(output.all.contains("room_expired roomId=over"), output.all)
        assertFalse(output.all.contains("Private plans"), output.all)
    }
}
