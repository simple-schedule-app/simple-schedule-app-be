package com.geekchat.server.auth.presentation.web

import com.geekchat.server.common.presentation.web.toResponseEntity
import com.geekchat.server.user.application.service.UserService
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Who the token's user is in chat. Signing up, logging in and renewing tokens are SSA's. */
@RestController
@RequestMapping("/auth")
class AuthController(
    private val userService: UserService,
) {
    @GetMapping("/me")
    fun getMe(@AuthenticationPrincipal userId: String): ResponseEntity<*> {
        return userService.getUser(userId).fold(
            onLeft = { it.toResponseEntity() },
            onRight = { user -> ResponseEntity.ok(UserMeResponse.from(user)) },
        )
    }
}
