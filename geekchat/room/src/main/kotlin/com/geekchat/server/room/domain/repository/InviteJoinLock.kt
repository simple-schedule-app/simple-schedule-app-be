package com.geekchat.server.room.domain.repository

/**
 * Serializes joins through invite links: locks the link with [code] and then its room until the current transaction
 * ends. A join's limit checks (maxUses, the room's member cap, already a member) then see every join that committed
 * before it, including joins through other links to the same room.
 */
fun interface InviteJoinLock {
    /** Does nothing when no link has [code]; the join then answers InviteLinkNotFound as before. */
    fun lockForJoin(code: String)

    companion object {
        /** For unit tests that mock the repositories. Spring injects the database lock. */
        val NONE = InviteJoinLock { }
    }
}
