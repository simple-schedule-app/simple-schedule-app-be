package com.geekchat.server.room.domain.event

/**
 * Published when a user joins a room (direct/group creation or invite-link join).
 *
 * The websocket module subscribes to register the user's live sessions with the
 * room so subsequent broadcasts reach them. Replaces the previous direct call into
 * WebSocketBroadcaster.joinRoom, removing the room→websocket coupling.
 *
 * Publish it inside the transaction that saves the membership: it is handled after that
 * transaction commits, on the same thread, and not at all if it rolls back or there is none.
 */
data class RoomMemberJoined(
    val userId: String,
    val roomId: String,
)
