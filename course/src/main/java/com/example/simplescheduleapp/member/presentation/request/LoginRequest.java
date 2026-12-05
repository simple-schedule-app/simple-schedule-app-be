package com.example.simplescheduleapp.member.presentation.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 로그인 요청.
 *
 * <p>길이 상한(64자)은 가입 규칙(아이디 20자, 비밀번호 30자)보다 넉넉하게 잡은 방어선이다. 상한이 없으면
 * 72바이트를 넘는 비밀번호가 bcrypt 검증에서 예외를 던졌고, 그 검증은 계정이 있을 때만 돌아서
 * "있는 아이디는 500, 없는 아이디는 401"로 계정 존재가 샜다. 여기서 계정 조회 전에 400으로 끊는다.
 * 글자 수 기준이라 멀티바이트 입력은 64자 안에서도 72바이트를 넘을 수 있어, {@code Password#match}도 따로 막는다.
 */
public record LoginRequest(
        @NotBlank(message = "아이디는 필수입니다.")
        @Size(max = MAX_LENGTH, message = "아이디가 너무 깁니다.")
        String username,

        @NotBlank(message = "비밀번호는 필수입니다.")
        @Size(max = MAX_LENGTH, message = "비밀번호가 너무 깁니다.")
        String password
) {

    private static final int MAX_LENGTH = 64;
}
