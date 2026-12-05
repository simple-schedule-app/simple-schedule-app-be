package com.example.simplescheduleapp.common.auth;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;

@Component
public class TokenService {

    private static final String MEMBER_ID_CLAIM = "memberId";
    private static final String ROLE_CLAIM = "role";
    private static final int MIN_SECRET_KEY_BYTES = 64;

    private final SecretKey secretKey;
    private final long accessTokenExpirationMillis;

    public TokenService(TokenProperty tokenProperty) {
        byte[] keyBytes = Decoders.BASE64URL.decode(tokenProperty.secretKey());
        // HS512는 64바이트 이상 키가 필요하다. 더 짧으면 기동은 되고 서명(로그인, 가입)에서만 실패해,
        // 무토큰 401만 보는 배포 스모크를 통과해 버린다. 그래서 기동 시점에 거부한다. 값은 메시지에 남기지 않는다.
        if (keyBytes.length < MIN_SECRET_KEY_BYTES) {
            throw new IllegalStateException("JWT 시크릿(token.secret-key)은 base64url로 디코딩해 "
                    + MIN_SECRET_KEY_BYTES + "바이트 이상이어야 한다(HS512). 지금은 " + keyBytes.length + "바이트다.");
        }
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        this.accessTokenExpirationMillis = tokenProperty.accessTokenExpirationMillis();
    }

    public Token createToken(Long memberId, Role role) {
        String accessToken = Jwts.builder()
                .claim(MEMBER_ID_CLAIM, memberId)
                .claim(ROLE_CLAIM, role.name())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + accessTokenExpirationMillis))
                .signWith(secretKey, Jwts.SIG.HS512)
                .compact();

        return new Token(accessToken);
    }

    public Long extractMemberId(String token) {
        Claims claims = parseClaims(token);
        Long memberId = claims.get(MEMBER_ID_CLAIM, Long.class);
        if (memberId != null) {
            return memberId;
        }
        // 관용 파서(ADR-0003 Stage 0): 계정 통합(Stage 5) 후 발급되는 토큰은 sub에 계정 id를 담는다.
        // 숫자가 아닌 sub(GeekChat UUID 토큰 등)는 이 서비스의 식별자가 아니므로 null.
        String subject = claims.getSubject();
        if (subject == null) {
            return null;
        }
        try {
            return Long.parseLong(subject);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public Role extractRole(String token) {
        String role = parseClaims(token).get(ROLE_CLAIM, String.class);
        return role == null ? null : Role.valueOf(role);
    }

    private Claims parseClaims(String token) {
        try {
            return Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException e) {
            throw new ApplicationException(TokenExceptionCode.EXPIRED_TOKEN);
        } catch (JwtException | IllegalArgumentException e) {
            // 서명 위조(SignatureException) 포함 모든 JWT 파싱 실패는 클라이언트 귀책이므로 401.
            // T5(500)는 JWT와 무관한 예기치 못한 예외에만 남긴다. (RoleInterceptor 계약: 제시된 토큰 검증 실패 → 401)
            throw new ApplicationException(TokenExceptionCode.INVALID_TOKEN);
        } catch (Exception e) {
            throw new ApplicationException(TokenExceptionCode.UNKNOWN_TOKEN);
        }
    }
}
