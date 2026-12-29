package com.example.simplescheduleapp.member.application;

import com.example.simplescheduleapp.common.auth.Role;

/**
 * 로그인 결과(application 계층 → presentation). 엔티티를 노출하지 않고 서버가 확정한 식별자와
 * 역할만 전달한다. 토큰에 싣는 username은 요청값을 정규화한 것과 같아 컨트롤러가 직접 만든다.
 * 로그인이 요청의 username이 아닌 것(이메일 등)도 받게 되면 여기에 담아야 한다.
 */
public record LoginResult(
        Long memberId,
        Role role
) {
}
