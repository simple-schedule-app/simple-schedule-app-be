package com.geekchat.server.auth.presentation.web

import com.geekchat.server.user.domain.model.User

data class UserMeResponse(
    val id: String,
    val nickname: String,
    val username: String?,
    val profileImageUrl: String?,
) {
    companion object {
        fun from(user: User): UserMeResponse = UserMeResponse(
            id = user.id,
            nickname = user.nickname,
            username = user.username,
            profileImageUrl = user.profileImageUrl,
        )
    }
}
