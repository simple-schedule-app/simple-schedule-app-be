package com.geekchat.server.room.infrastructure.persistence.adapter

import com.geekchat.server.room.infrastructure.persistence.entity.ChatRoomJpaEntity
import com.geekchat.server.room.infrastructure.persistence.entity.ChatRoomMemberJpaEntity
import com.geekchat.server.room.infrastructure.persistence.repository.SpringDataChatRoomMemberRepository
import com.geekchat.server.room.infrastructure.persistence.repository.SpringDataChatRoomRepository
import com.geekchat.server.user.infrastructure.persistence.repository.SpringDataUserRepository
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class ChatRoomRepositoryAdapter(
    private val jpaRepository: SpringDataChatRoomRepository,
) : ChatRoomRepository {

    override fun findById(id: String): ChatRoom? =
        jpaRepository.findById(id).orElse(null)?.toDomain()

    override fun findDirectRoomBetween(userId1: String, userId2: String): ChatRoom? =
        jpaRepository.findDirectRoomBetween(userId1, userId2)?.toDomain()

    override fun findAllByUserId(userId: String): List<ChatRoom> =
        jpaRepository.findAllByUserId(userId).map { it.toDomain() }

    override fun save(chatRoom: ChatRoom): ChatRoom =
        jpaRepository.save(ChatRoomJpaEntity.fromDomain(chatRoom)).toDomain()

    @Transactional
    override fun recordMessageAt(roomId: String, at: Instant): Boolean =
        jpaRepository.recordMessageAt(roomId, at, Instant.now()) > 0

    override fun countMembers(roomId: String): Int =
        jpaRepository.countMembers(roomId)

    override fun findExpiredRooms(now: Instant): List<ChatRoom> =
        jpaRepository.findExpiredRooms(now).map { it.toDomain() }

    override fun findExpiringRoomsSoon(now: Instant, threshold: Instant): List<ChatRoom> =
        jpaRepository.findExpiringRoomsSoon(now, threshold).map { it.toDomain() }

    @Transactional
    override fun softDelete(roomId: String, now: Instant) {
        jpaRepository.softDeleteById(roomId, now)
    }
}

@Repository
class ChatRoomMemberRepositoryAdapter(
    private val jpaRepository: SpringDataChatRoomMemberRepository,
    private val userJpaRepository: SpringDataUserRepository,
    private val chatRoomJpaRepository: SpringDataChatRoomRepository,
) : ChatRoomMemberRepository {

    override fun findByUserIdAndChatRoomId(userId: String, chatRoomId: String): ChatRoomMember? =
        jpaRepository.findByUserIdAndChatRoomId(userId, chatRoomId)?.toDomain()

    override fun findAllByChatRoomId(chatRoomId: String): List<ChatRoomMember> =
        jpaRepository.findAllByChatRoomId(chatRoomId).map { it.toDomain() }

    override fun findAllByUserId(userId: String): List<ChatRoomMember> =
        jpaRepository.findAllByUserId(userId).map { it.toDomain() }

    override fun save(member: ChatRoomMember): ChatRoomMember {
        val userEntity = userJpaRepository.getReferenceById(member.userId)
        val chatRoomEntity = chatRoomJpaRepository.getReferenceById(member.chatRoomId)
        return jpaRepository.save(
            ChatRoomMemberJpaEntity.fromDomain(member, userEntity, chatRoomEntity),
        ).toDomain()
    }

    @Transactional
    override fun advanceLastReadAt(userId: String, chatRoomId: String, readAt: Instant): Boolean =
        jpaRepository.advanceLastReadAt(userId, chatRoomId, readAt, Instant.now()) > 0

    override fun existsByUserIdAndChatRoomId(userId: String, chatRoomId: String): Boolean =
        jpaRepository.existsByUserIdAndChatRoomId(userId, chatRoomId)

    @Transactional
    override fun deleteAllByChatRoomId(chatRoomId: String) {
        jpaRepository.deleteAllByChatRoomId(chatRoomId)
    }
}
