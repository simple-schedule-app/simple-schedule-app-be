package com.example.simplescheduleapp.member.presentation.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 로그인 요청.
 *
 * <p>길이 상한은 계정 조회 전에 400으로 끊는 방어선이다. 상한이 없으면 72바이트를 넘는 비밀번호가 bcrypt
 * 검증에서 예외를 던졌고, 그 검증은 계정이 있을 때만 돌아서 "있는 아이디는 500, 없는 아이디는 401"로
 * 계정 존재가 샜다.
 * <ul>
 *   <li>아이디 64자: 컬럼이 {@code varchar(50)}이라 이보다 긴 아이디는 존재할 수 없다.</li>
 *   <li>비밀번호 72자: bcrypt가 받는 ASCII 비밀번호는 하나도 막지 않는다. 가입 규칙(8~30자)이 생기기 전
 *       (2025-04-27 이전) 계정은 더 긴 비밀번호를 가질 수 있어 가입 규칙에 맞춰 줄이지 않았다.</li>
 * </ul>
 * 글자 수 기준이라 멀티바이트 입력은 72자 안에서도 72바이트를 넘을 수 있다. 그건 {@code Password#match}가
 * 불일치로 처리해, 틀린 비밀번호와 같은 401이 된다.
 */
public record LoginRequest(
        @NotBlank(message = "아이디는 필수입니다.")
        @Size(max = USERNAME_MAX_LENGTH, message = "아이디가 너무 깁니다.")
        String username,

        @NotBlank(message = "비밀번호는 필수입니다.")
        @Size(max = PASSWORD_MAX_LENGTH, message = "비밀번호가 너무 깁니다.")
        String password
) {

    private static final int USERNAME_MAX_LENGTH = 64;
    private static final int PASSWORD_MAX_LENGTH = 72;
}
