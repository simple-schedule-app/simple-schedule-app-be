package com.example.simplescheduleapp.common.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 서명 키(HS512)는 base64url로 디코딩해 64바이트 이상이어야 한다.
 *
 * <p>짧은 키로도 기동은 되고 로그인과 가입에서만 서명이 실패하면, 무토큰 401만 보는 배포 스모크는 통과한다.
 * 그래서 기동 시점에 거부한다.
 */
@DisplayName("TokenService 의 시크릿 길이 검사는")
class TokenServiceSecretLengthTest {

    private static String base64UrlOf(int bytes) {
        byte[] raw = new byte[bytes];
        Arrays.fill(raw, (byte) 7);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    @DisplayName("디코딩 결과가 63바이트면 기동을 거부하고, 메시지에 시크릿 값을 남기지 않는다")
    @Test
    void rejectsSecretShorterThan64Bytes() {
        String secret = base64UrlOf(63);

        assertThatThrownBy(() -> new TokenService(new TokenProperty(secret, 1_000L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("64")
                .hasMessageContaining("63")
                .hasMessageNotContaining(secret);
    }

    @DisplayName("48바이트 키(예전 문서의 base64 48 명령)도 거부한다")
    @Test
    void rejectsFortyEightByteSecret() {
        assertThatThrownBy(() -> new TokenService(new TokenProperty(base64UrlOf(48), 1_000L)))
                .isInstanceOf(IllegalStateException.class);
    }

    @DisplayName("디코딩 결과가 정확히 64바이트면 받고, 토큰을 발급할 수 있다")
    @Test
    void acceptsExactly64Bytes() {
        TokenService tokenService = new TokenService(new TokenProperty(base64UrlOf(64), 60_000L));

        assertThat(tokenService.createToken(1L, Role.STUDENT, "jungsehui").accessToken()).isNotBlank();
    }
}
