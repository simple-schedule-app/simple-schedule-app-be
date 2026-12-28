package com.geekchat.server.room.application.service

import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.user.domain.repository.UserRepository
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.event.RoomMemberJoined
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.user.domain.model.User
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

data class RoomWithMembers(
    val room: ChatRoom,
    val members: List<MemberInfo>,
    /** How far the requesting user has read this room; null if never. */
    val myLastReadAt: Instant? = null,
)

data class MemberInfo(
    val userId: String,
    val nickname: String,
    val profileImageUrl: String? = null,
)

@Service
class ChatRoomService(
    private val chatRoomRepository: ChatRoomRepository,
    private val chatRoomMemberRepository: ChatRoomMemberRepository,
    private val userRepository: UserRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    @Transactional
    fun setRoomMuted(userId: String, roomId: String, muted: Boolean): Either<ChatError, Unit> {
        val member = chatRoomMemberRepository.findByUserIdAndChatRoomId(userId, roomId)
            ?: return Either.Left(ChatError.NotRoomMember(userId, roomId))
        chatRoomMemberRepository.save(member.withMuted(muted))
        return Either.Right(Unit)
    }

    fun getRoomsForUser(userId: String): Either<ChatError, List<RoomWithMembers>> {
        val rooms = chatRoomRepository.findAllByUserId(userId)

        val result = rooms.map { room ->
            val members = chatRoomMemberRepository.findAllByChatRoomId(room.id)
            val memberInfos = members.mapNotNull { member ->
                userRepository.findById(member.userId)?.let { user ->
                    MemberInfo(
                        userId = user.id,
                        nickname = user.nickname,
                        profileImageUrl = user.profileImageUrl,
                    )
                }
            }
            RoomWithMembers(
                room = room,
                members = memberInfos,
                myLastReadAt = members.lastReadAtOf(userId),
            )
        }

        return Either.Right(result)
    }

    @Transactional
    fun createRoom(
        userId: String,
        memberIds: List<String>,
        name: String?,
        ttlHours: Long? = null,
    ): Either<ChatError, RoomWithMembers> {
        return if (memberIds.size == 1 && name == null) {
            findOrCreateDirectRoom(userId, memberIds[0])
        } else {
            createGroupRoom(userId, memberIds, name, ttlHours)
        }
    }

    private fun findOrCreateDirectRoom(
        userId: String,
        otherUserId: String,
    ): Either<ChatError, RoomWithMembers> {
        userRepository.findById(otherUserId)
            ?: return Either.Left(ChatError.UserNotFound(otherUserId))

        val existingRoom = chatRoomRepository.findDirectRoomBetween(userId, otherUserId)
        if (existingRoom != null) {
            return loadRoomWithMembers(existingRoom, userId)
        }

        val room = chatRoomRepository.save(
            ChatRoom(
                id = UUID.randomUUID().toString(),
                type = ChatRoomType.DIRECT,
            ),
        )

        addMember(room.id, userId)
        addMember(room.id, otherUserId)

        joinRoomForUsers(room.id, listOf(userId, otherUserId))
        return loadRoomWithMembers(room, userId)
    }

    private fun createGroupRoom(
        userId: String,
        memberIds: List<String>,
        name: String?,
        ttlHours: Long? = null,
    ): Either<ChatError, RoomWithMembers> {
        val allMemberIds = (listOf(userId) + memberIds).distinct()

        for (memberId in allMemberIds) {
            if (memberId != userId) {
                userRepository.findById(memberId)
                    ?: return Either.Left(ChatError.UserNotFound(memberId))
            }
        }

        if (allMemberIds.size > ChatRoom.MAX_GROUP_MEMBERS) {
            return Either.Left(ChatError.RoomFull("", ChatRoom.MAX_GROUP_MEMBERS))
        }

        val expiresAt = ttlHours?.let { Instant.now().plus(it, ChronoUnit.HOURS) }

        val room = chatRoomRepository.save(
            ChatRoom(
                id = UUID.randomUUID().toString(),
                type = ChatRoomType.GROUP,
                name = name ?: "Group",
                expiresAt = expiresAt,
            ),
        )

        allMemberIds.forEach { memberId -> addMember(room.id, memberId) }

        joinRoomForUsers(room.id, allMemberIds)
        return loadRoomWithMembers(room, userId)
    }

    private fun addMember(roomId: String, userId: String) {
        chatRoomMemberRepository.save(
            ChatRoomMember(
                id = UUID.randomUUID().toString(),
                userId = userId,
                chatRoomId = roomId,
            ),
        )
    }

    private fun joinRoomForUsers(roomId: String, userIds: List<String>) {
        userIds.forEach { userId -> eventPublisher.publishEvent(RoomMemberJoined(userId = userId, roomId = roomId)) }
    }

    private fun loadRoomWithMembers(room: ChatRoom, userId: String): Either<ChatError, RoomWithMembers> {
        val members = chatRoomMemberRepository.findAllByChatRoomId(room.id)
        val memberInfos = members.mapNotNull { member ->
            userRepository.findById(member.userId)?.let { user ->
                MemberInfo(userId = user.id, nickname = user.nickname, profileImageUrl = user.profileImageUrl)
            }
        }
        return Either.Right(RoomWithMembers(room = room, members = memberInfos, myLastReadAt = members.lastReadAtOf(userId)))
    }

    private fun List<ChatRoomMember>.lastReadAtOf(userId: String): Instant? = find { it.userId == userId }?.lastReadAt
}
