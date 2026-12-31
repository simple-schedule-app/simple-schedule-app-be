package com.example.simplescheduleapp.common.auth;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.SecretKey;
import java.security.Key;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 액세스 토큰의 발급과 검증. SSA가 유일한 발급자이고, 채팅 서버는 같은 공개키로 검증만 한다
 * (docs/plans/account-full-merge.md M2, M3).
 *
 * <p>키 파일이 설정되면 Ed25519로 발급한다. 그때 {@code secretKey}(HS512)는 전환 전에 발급한 토큰을 검증하는 데만
 * 쓰고, 설정에서 비우면 옛 토큰을 거부한다. 키 파일이 없으면(로컬과 테스트) HS512로 발급한다.
 */
@Slf4j
@Component
public class TokenService {

    /** 채팅 서버가 같은 값을 검사한다. 바꾸면 채팅 인증이 끊긴다. */
    static final String ISSUER = "ssa";

    private static final String MEMBER_ID_CLAIM = "memberId";
    private static final String ROLE_CLAIM = "role";
    private static final String USERNAME_CLAIM = "username";
    private static final int MIN_SECRET_KEY_BYTES = 64;

    private final SecretKey secretKey;
    private final PrivateKey signingKey;
    private final String signingKeyId;
    private final Map<String, PublicKey> verificationKeys;
    private final JwtParser parser;
    private final long accessTokenExpirationMillis;

    public TokenService(TokenProperty tokenProperty) {
        boolean hasPrivateKey = StringUtils.hasText(tokenProperty.privateKeyPath());
        if (hasPrivateKey != StringUtils.hasText(tokenProperty.publicKeysPath())) {
            throw new IllegalStateException("token.private-key-path와 token.public-keys-path는 함께 설정해야 한다.");
        }
        if (hasPrivateKey) {
            this.signingKey = Ed25519KeyFile.readPrivateKey(tokenProperty.privateKeyPath());
            this.verificationKeys = Ed25519KeyFile.readPublicKeys(tokenProperty.publicKeysPath());
            this.signingKeyId = findKeyId(signingKey, verificationKeys);
        } else {
            this.signingKey = null;
            this.verificationKeys = new LinkedHashMap<>(); // Map.of()는 kid 없는 토큰의 get(null)에서 예외를 던진다
            this.signingKeyId = null;
        }
        // 키 파일이 있으면 비워도 된다. 없으면 서명할 키가 이것뿐이다.
        this.secretKey = hasPrivateKey && !StringUtils.hasText(tokenProperty.secretKey())
                ? null
                : readSecretKey(tokenProperty.secretKey());
        this.parser = Jwts.parser().keyLocator(this::verificationKey).build();
        this.accessTokenExpirationMillis = tokenProperty.accessTokenExpirationMillis();
        // 배포와 키 교체 뒤에 어떤 키로 서명하는지 확인하는 줄이다(deploy/README.md §1). 키 id는 공개값이다.
        log.info("token_signing alg={} kid={} verificationKeys={} acceptsHs512={}",
                hasPrivateKey ? "EdDSA" : "HS512", signingKeyId, verificationKeys.size(), secretKey != null);
    }

    private static SecretKey readSecretKey(String value) {
        byte[] keyBytes = Decoders.BASE64URL.decode(value);
        // HS512는 64바이트 이상 키가 필요하다. 더 짧으면 기동은 되고 서명(로그인, 가입)에서만 실패해,
        // 무토큰 401만 보는 배포 스모크를 통과해 버린다. 그래서 기동 시점에 거부한다. 값은 메시지에 남기지 않는다.
        if (keyBytes.length < MIN_SECRET_KEY_BYTES) {
            throw new IllegalStateException("JWT 시크릿(token.secret-key)은 base64url로 디코딩해 "
                    + MIN_SECRET_KEY_BYTES + "바이트 이상이어야 한다(HS512). 지금은 " + keyBytes.length + "바이트다.");
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    /** 개인키의 짝을 찾는다. 짝이 없으면 발급한 토큰을 아무도 검증하지 못하므로 기동을 막는다. */
    private static String findKeyId(PrivateKey signingKey, Map<String, PublicKey> verificationKeys) {
        String probe = Jwts.builder().subject("probe").signWith(signingKey, Jwts.SIG.EdDSA).compact();
        for (Map.Entry<String, PublicKey> entry : verificationKeys.entrySet()) {
            try {
                Jwts.parser().verifyWith(entry.getValue()).build().parseSignedClaims(probe);
                return entry.getKey();
            } catch (JwtException e) {
                // 다른 키의 공개키다. 다음 키를 본다.
            }
        }
        throw new IllegalStateException("서명 키(token.private-key-path)의 짝이 token.public-keys-path에 없다.");
    }

    /**
     * @param username account의 username(소문자). 채팅 서버가 처음 온 회원의 사용자를 만들 때 쓴다
     */
    public Token createToken(Long memberId, Role role, String username) {
        Date now = new Date();
        JwtBuilder builder = Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(memberId))
                .claim(MEMBER_ID_CLAIM, memberId)
                .claim(ROLE_CLAIM, role.name())
                .claim(USERNAME_CLAIM, username)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + accessTokenExpirationMillis));

        if (signingKey == null) {
            builder.signWith(secretKey, Jwts.SIG.HS512);
        } else {
            builder.header().keyId(signingKeyId).and().signWith(signingKey, Jwts.SIG.EdDSA);
        }
        return new Token(builder.compact());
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

    /** 헤더의 알고리즘이 고르는 검증 키. null이면 파서가 토큰을 거부한다. */
    private Key verificationKey(Header header) {
        if (!(header instanceof JwsHeader jwsHeader)) {
            return null;
        }
        return isEdDsa(jwsHeader) ? verificationKeys.get(jwsHeader.getKeyId()) : secretKey;
    }

    private static boolean isEdDsa(JwsHeader header) {
        return Jwts.SIG.EdDSA.getId().equals(header.getAlgorithm());
    }

    private Claims parseClaims(String token) {
        try {
            Jws<Claims> jws = parser.parseSignedClaims(token);
            Claims claims = jws.getPayload();
            // 전환 전의 HS512 토큰에는 iss가 없다.
            if (isEdDsa(jws.getHeader()) && !ISSUER.equals(claims.getIssuer())) {
                throw new ApplicationException(TokenExceptionCode.INVALID_TOKEN);
            }
            return claims;
        } catch (ApplicationException e) {
            throw e;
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
