package com.geekchat.server.room.presentation.web

import com.geekchat.server.room.application.service.MemberInfo
import com.geekchat.server.room.application.service.RoomWithMembers
import jakarta.validation.constraints.NotEmpty

// --- Requests ---

data class CreateRoomRequest(
    @field:NotEmpty(message = "memberIds is required")
    val memberIds: List<String> = emptyList(),
    val name: String? = null,
    val ttlHours: Long? = null,
)

data class MuteRoomRequest(
    val muted: Boolean = false,
)

// --- Responses ---

data class RoomListResponse(
    val id: String,
    val type: String,
    val name: String?,
    val lastMessageAt: String?,
    /** The requesting user's own read position; null if they never read the room. */
    val lastReadAt: String?,
    val expiresAt: String?,
    val members: List<RoomMemberResponse>,
) {
    companion object {
        fun from(roomWithMembers: RoomWithMembers): RoomListResponse = RoomListResponse(
            id = roomWithMembers.room.id,
            type = roomWithMembers.room.type.name,
            name = roomWithMembers.room.name,
            lastMessageAt = roomWithMembers.room.lastMessageAt?.toString(),
            lastReadAt = roomWithMembers.myLastReadAt?.toString(),
            expiresAt = roomWithMembers.room.expiresAt?.toString(),
            members = roomWithMembers.members.map { RoomMemberResponse.from(it) },
        )
    }
}

data class RoomMemberResponse(
    val userId: String,
    val nickname: String,
    val profileImageUrl: String?,
) {
    companion object {
        fun from(info: MemberInfo): RoomMemberResponse = RoomMemberResponse(
            userId = info.userId,
            nickname = info.nickname,
            profileImageUrl = info.profileImageUrl,
        )
    }
}

data class CreateRoomResponse(
    val id: String,
    val type: String,
    val name: String?,
    val expiresAt: String?,
    val members: List<CreateRoomMemberResponse>,
) {
    companion object {
        fun from(roomWithMembers: RoomWithMembers): CreateRoomResponse = CreateRoomResponse(
            id = roomWithMembers.room.id,
            type = roomWithMembers.room.type.name,
            name = roomWithMembers.room.name,
            expiresAt = roomWithMembers.room.expiresAt?.toString(),
            members = roomWithMembers.members.map {
                CreateRoomMemberResponse(userId = it.userId, nickname = it.nickname)
            },
        )
    }
}

data class CreateRoomMemberResponse(
    val userId: String,
    val nickname: String,
)
