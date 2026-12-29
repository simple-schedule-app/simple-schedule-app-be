package com.example.simplescheduleapp.common.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * 토큰 설정.
 *
 * @param secretKey      HS512 키(base64url, 64바이트 이상). 키 파일이 있으면 옛 토큰 검증에만 쓰고, 비우면 옛 토큰을 거부한다
 * @param privateKeyPath 서명용 Ed25519 개인키(PKCS#8 PEM) 경로. 비우면 HS512로 발급한다(로컬과 테스트)
 * @param publicKeysPath 검증용 공개키(PEM) 경로. 키를 교체할 때는 한 파일에 여러 개를 이어 둔다. 채팅 서버도 같은 파일을 읽는다
 */
@ConfigurationProperties("token")
public record TokenProperty(
        String secretKey,
        long accessTokenExpirationMillis,
        String privateKeyPath,
        String publicKeysPath
) {
    @ConstructorBinding
    public TokenProperty {
    }

    /** 키 파일 없이 HS512만 쓰는 설정. */
    public TokenProperty(String secretKey, long accessTokenExpirationMillis) {
        this(secretKey, accessTokenExpirationMillis, null, null);
    }
}
