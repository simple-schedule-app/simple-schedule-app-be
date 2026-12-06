package com.geekchat.server.room.application.service

import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.domain.repository.InviteJoinLock
import com.geekchat.server.room.domain.repository.InviteLinkRepository
import com.geekchat.server.user.domain.repository.UserRepository
import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.domain.event.RoomMemberJoined
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.model.InviteLink
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@Service
class InviteLinkService(
    private val inviteLinkRepository: InviteLinkRepository,
    private val chatRoomRepository: ChatRoomRepository,
    private val chatRoomMemberRepository: ChatRoomMemberRepository,
    private val userRepository: UserRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val joinLock: InviteJoinLock = InviteJoinLock.NONE,
) {
    @Transactional
    fun createInviteLink(
        roomId: String,
        creatorId: String,
        ttlHours: Long = 24,
        maxUses: Int? = null,
    ): Either<ChatError, InviteLink> {
        val room = chatRoomRepository.findById(roomId)
            ?: return Either.Left(ChatError.RoomNotFound(roomId))

        if (!chatRoomMemberRepository.existsByUserIdAndChatRoomId(creatorId, roomId)) {
            return Either.Left(ChatError.NotRoomMember(creatorId, roomId))
        }

        // Checked after membership so a non-member learns nothing about the room's type.
        if (room.type == ChatRoomType.DIRECT) {
            return Either.Left(ChatError.InviteNotAllowedForDirectRoom(roomId))
        }

        val link = InviteLink(
            id = UUID.randomUUID().toString(),
            code = InviteLink.generateCode(),
            roomId = roomId,
            creatorId = creatorId,
            expiresAt = Instant.now().plus(ttlHours, ChronoUnit.HOURS),
            maxUses = maxUses,
        )

        return Either.Right(inviteLinkRepository.save(link))
    }

    @Transactional
    fun joinByInviteCode(code: String, userId: String): Either<ChatError, RoomWithMembers> {
        // Before any read: the checks below (uses, member cap, already a member) must see concurrent joins.
        joinLock.lockForJoin(code)

        val link = inviteLinkRepository.findByCode(code)
            ?: return Either.Left(ChatError.InviteLinkNotFound(code))

        if (link.isExpired()) {
            return Either.Left(ChatError.InviteLinkExpired(code))
        }

        if (link.isMaxUsesReached()) {
            return Either.Left(ChatError.InviteLinkMaxUsesReached(code))
        }

        if (chatRoomMemberRepository.existsByUserIdAndChatRoomId(userId, link.roomId)) {
            return Either.Left(ChatError.AlreadyRoomMember(userId, link.roomId))
        }

        val room = chatRoomRepository.findById(link.roomId)
            ?: return Either.Left(ChatError.RoomNotFound(link.roomId))

        // Also for links created before createInviteLink refused direct rooms.
        if (room.type == ChatRoomType.DIRECT) {
            return Either.Left(ChatError.InviteNotAllowedForDirectRoom(room.id))
        }

        val memberCount = chatRoomRepository.countMembers(link.roomId)
        if (memberCount >= room.maxMembers) {
            return Either.Left(ChatError.RoomFull(link.roomId, room.maxMembers))
        }

        chatRoomMemberRepository.save(
            ChatRoomMember(
                id = UUID.randomUUID().toString(),
                userId = userId,
                chatRoomId = link.roomId,
            ),
        )

        inviteLinkRepository.save(link.withIncrementedUses())
        eventPublisher.publishEvent(RoomMemberJoined(userId = userId, roomId = link.roomId))

        val members = chatRoomMemberRepository.findAllByChatRoomId(room.id)
        val memberInfos = members.mapNotNull { member ->
            userRepository.findById(member.userId)?.let { user ->
                MemberInfo(userId = user.id, nickname = user.nickname, profileImageUrl = user.profileImageUrl)
            }
        }
        return Either.Right(RoomWithMembers(room = room, members = memberInfos))
    }
}
