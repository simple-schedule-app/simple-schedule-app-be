package com.geekchat.server.room.domain.repository

import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import java.time.Instant

interface ChatRoomRepository {
    fun findById(id: String): ChatRoom?
    fun findDirectRoomBetween(userId1: String, userId2: String): ChatRoom?
    fun findAllByUserId(userId: String): List<ChatRoom>
    fun save(chatRoom: ChatRoom): ChatRoom

    /**
     * Records that a message was stored in the room at [at]. The room's lastMessageAt moves to it unless it is later
     * already: of messages sent at the same time, the latest stays.
     *
     * Returns whether the room is still there, also when its time did not move. If it is not (it expired), the caller
     * must not keep the message: nothing cleans up an expired room again.
     *
     * Locks the room until the transaction ends. A room this transaction loaded before keeps its old time.
     */
    fun recordMessageAt(roomId: String, at: Instant): Boolean

    fun countMembers(roomId: String): Int
    fun findExpiredRooms(now: Instant): List<ChatRoom>
    fun findExpiringRoomsSoon(now: Instant, threshold: Instant): List<ChatRoom>
    fun softDelete(roomId: String, now: Instant)
}

interface ChatRoomMemberRepository {
    fun findByUserIdAndChatRoomId(userId: String, chatRoomId: String): ChatRoomMember?
    fun findAllByChatRoomId(chatRoomId: String): List<ChatRoomMember>
    fun findAllByUserId(userId: String): List<ChatRoomMember>
    fun save(member: ChatRoomMember): ChatRoomMember

    /**
     * Moves the member's read position forward to [readAt], atomically: of simultaneous calls the latest time stays.
     * Returns whether it moved: false when it is already there or later, or when there is no such member.
     *
     * A member this transaction loaded before keeps its old position, even if loaded again.
     *
     * Locks the member until the transaction ends. A transaction that also writes the room must write the room first.
     */
    fun advanceLastReadAt(userId: String, chatRoomId: String, readAt: Instant): Boolean

    fun existsByUserIdAndChatRoomId(userId: String, chatRoomId: String): Boolean
    fun deleteAllByChatRoomId(chatRoomId: String)
}
