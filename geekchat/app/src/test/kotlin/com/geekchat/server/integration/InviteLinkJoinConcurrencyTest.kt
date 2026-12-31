package com.geekchat.server.integration

import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.room.application.service.InviteLinkService
import com.geekchat.server.room.domain.model.ChatRoom
import com.geekchat.server.room.domain.model.ChatRoomMember
import com.geekchat.server.room.domain.model.ChatRoomType
import com.geekchat.server.room.domain.model.InviteLink
import com.geekchat.server.room.domain.repository.ChatRoomMemberRepository
import com.geekchat.server.room.domain.repository.ChatRoomRepository
import com.geekchat.server.room.domain.repository.InviteLinkRepository
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Simultaneous joins through invite links, against the real database (H2): a link's maxUses and a room's member cap
 * must hold. Each join checks the limits and then inserts, so concurrent joins have to wait for one another.
 */
@SpringBootTest
@ActiveProfiles("test", "dev")
class InviteLinkJoinConcurrencyTest {

    @Autowired lateinit var inviteLinkService: InviteLinkService
    @Autowired lateinit var inviteLinkRepository: InviteLinkRepository
    @Autowired lateinit var chatRoomRepository: ChatRoomRepository
    @Autowired lateinit var chatRoomMemberRepository: ChatRoomMemberRepository
    @Autowired lateinit var userRepository: UserRepository

    private fun newUser(): String = userRepository.save(User(id = UUID.randomUUID().toString(), nickname = "Racer")).id

    private fun groupRoom(memberIds: List<String>): String {
        val room = chatRoomRepository.save(ChatRoom(id = UUID.randomUUID().toString(), type = ChatRoomType.GROUP, name = "Race"))
        memberIds.forEach {
            chatRoomMemberRepository.save(ChatRoomMember(id = UUID.randomUUID().toString(), userId = it, chatRoomId = room.id))
        }
        return room.id
    }

    // 24 hours: on a JVM outside UTC, H2 reads expires_at back shifted by the zone offset (a separate issue), and a
    // shorter link would come back already expired.
    private fun link(roomId: String, creatorId: String, maxUses: Int? = null): String =
        inviteLinkRepository.save(
            InviteLink(
                id = UUID.randomUUID().toString(), code = InviteLink.generateCode(), roomId = roomId,
                creatorId = creatorId, expiresAt = Instant.now().plus(24, ChronoUnit.HOURS), maxUses = maxUses,
            ),
        ).code

    /** One thread per join, all released together. */
    private fun joinAllAtOnce(joins: List<Pair<String, String>>): List<Either<ChatError, Any>> {
        val pool = Executors.newFixedThreadPool(joins.size)
        val start = CountDownLatch(1)
        try {
            val futures = joins.map { (code, userId) ->
                pool.submit<Either<ChatError, Any>> {
                    start.await()
                    inviteLinkService.joinByInviteCode(code, userId)
                }
            }
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun errors(results: List<Either<ChatError, Any>>) = results.filterIsInstance<Either.Left<ChatError>>().map { it.value }

    @Test
    fun `a link with maxUses 1 lets exactly one of eight simultaneous joins in`() {
        val owner = newUser()
        val roomId = groupRoom(listOf(owner))
        val code = link(roomId, owner, maxUses = 1)

        val results = joinAllAtOnce(List(8) { code to newUser() })

        assertEquals(1, results.count { it.isRight }, "results=$results")
        assertTrue(errors(results).all { it is ChatError.InviteLinkMaxUsesReached }, "results=$results")
        assertEquals(1, inviteLinkRepository.findByCode(code)!!.currentUses)
        assertEquals(2, chatRoomRepository.countMembers(roomId))
    }

    @Test
    fun `the last seat goes to exactly one of six joins through different links`() {
        val members = List(ChatRoom.MAX_GROUP_MEMBERS - 1) { newUser() }
        val roomId = groupRoom(members)
        // A link per joiner, so only the room (not a shared link) can make them wait for each other.
        val joins = List(6) { link(roomId, members.first()) to newUser() }

        val results = joinAllAtOnce(joins)

        assertEquals(1, results.count { it.isRight }, "results=$results")
        assertTrue(errors(results).all { it is ChatError.RoomFull }, "results=$results")
        assertEquals(ChatRoom.MAX_GROUP_MEMBERS, chatRoomRepository.countMembers(roomId))
    }
}
