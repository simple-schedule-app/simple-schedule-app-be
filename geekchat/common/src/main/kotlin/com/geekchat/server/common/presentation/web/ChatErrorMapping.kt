package com.geekchat.server.common.presentation.web

import com.geekchat.server.common.error.ChatError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity

fun ChatError.toResponseEntity(): ResponseEntity<ErrorResponse> {
    val status = when (this) {
        is ChatError.TokenNotProvided,
        is ChatError.TokenExpired,
        is ChatError.InvalidToken,
        is ChatError.NotAuthenticated,
        -> HttpStatus.UNAUTHORIZED

        is ChatError.NotRoomMember,
        is ChatError.AccountWithdrawn,
        -> HttpStatus.FORBIDDEN

        is ChatError.UserNotFound,
        is ChatError.RoomNotFound,
        is ChatError.MessageNotFound,
        is ChatError.InviteLinkNotFound,
        -> HttpStatus.NOT_FOUND

        is ChatError.InviteLinkExpired,
        is ChatError.InviteLinkMaxUsesReached,
        -> HttpStatus.GONE

        is ChatError.UsernameAlreadyTaken,
        is ChatError.DirectRoomAlreadyExists,
        is ChatError.AlreadyRoomMember,
        -> HttpStatus.CONFLICT

        is ChatError.InvalidUsername,
        is ChatError.InvalidNickname,
        is ChatError.MessageTooLong,
        is ChatError.EmptyMessage,
        is ChatError.RoomFull,
        is ChatError.InviteNotAllowedForDirectRoom,
        is ChatError.RateLimited,
        is ChatError.MaxConnectionsExceeded,
        -> HttpStatus.BAD_REQUEST

        is ChatError.Internal -> HttpStatus.INTERNAL_SERVER_ERROR
    }

    return ResponseEntity.status(status).body(
        ErrorResponse(
            statusCode = status.value(),
            message = this.message,
            error = status.reasonPhrase,
        ),
    )
}
