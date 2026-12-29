package com.example.simplescheduleapp.common.auth;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 채팅 서버와 나눠 쓰는 토큰의 계약(docs/plans/account-full-merge.md M2, M3).
 *
 * <p>헤더와 클레임의 이름은 상수를 쓰지 않고 글자로 적는다. 채팅 서버는 다른 빌드라 상수를 공유하지 않으므로,
 * 여기서 이름이 바뀌면 이 테스트가 먼저 깨져야 한다.
 */
@DisplayName("Ed25519 키가 설정된 TokenService 은(는)")
class TokenServiceEd25519Test {

    private static final String LEGACY_SECRET = Base64.getUrlEncoder().encodeToString(
            "this-is-a-test-only-secret-key-for-token-service-unit-tests-64bytes!!".getBytes());
    private static final long ONE_HOUR = 3_600_000L;

    @TempDir
    private Path dir;

    private final KeyPair keyPair = newKeyPair("Ed25519");
    private String privateKeyPath;
    private String publicKeysPath;
    private TokenService tokenService;

    @BeforeEach
    void setUp() {
        privateKeyPath = write("private.pem", pem("PRIVATE KEY", keyPair.getPrivate()));
        publicKeysPath = write("public.pem", pem("PUBLIC KEY", keyPair.getPublic()));
        tokenService = serviceWith(null);
    }

    private TokenService serviceWith(String legacySecret) {
        return new TokenService(new TokenProperty(legacySecret, ONE_HOUR, privateKeyPath, publicKeysPath));
    }

    @DisplayName("채팅 서버가 읽는 헤더와 클레임을 모두 싣는다")
    @Test
    void carriesTheClaimsTheChatServerReads() throws Exception {
        String token = tokenService.createToken(42L, Role.TUTOR, "jungsehui").accessToken();

        String expectedKeyId = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(keyPair.getPublic().getEncoded()));
        assertThat(decoded(token, 0))
                .contains("\"alg\":\"EdDSA\"")
                .contains("\"kid\":\"" + expectedKeyId + "\"");
        assertThat(decoded(token, 1))
                .contains("\"iss\":\"ssa\"")
                .contains("\"sub\":\"42\"")
                .contains("\"memberId\":42")
                .contains("\"role\":\"TUTOR\"")
                .contains("\"username\":\"jungsehui\"")
                .contains("\"iat\":")
                .contains("\"exp\":");
    }

    @DisplayName("발급한 토큰에서 회원 id와 역할을 복원한다")
    @Test
    void readsBackItsOwnToken() {
        String token = tokenService.createToken(42L, Role.TUTOR, "jungsehui").accessToken();

        assertThat(tokenService.extractMemberId(token)).isEqualTo(42L);
        assertThat(tokenService.extractRole(token)).isEqualTo(Role.TUTOR);
    }

    @DisplayName("만료된 토큰은 EXPIRED_TOKEN이다")
    @Test
    void refusesAnExpiredToken() {
        TokenService expired = new TokenService(new TokenProperty(null, -1_000L, privateKeyPath, publicKeysPath));

        assertRefused(expired.createToken(1L, Role.STUDENT, "jungsehui").accessToken(), TokenExceptionCode.EXPIRED_TOKEN);
    }

    @Nested
    @DisplayName("전환 전에 발급한 HS512 토큰을")
    class LegacyToken {

        // 전환 전의 TokenService가 만든 모양 그대로다. iss, sub, username이 없다.
        private final String legacyToken = Jwts.builder()
                .claim("memberId", 7L)
                .claim("role", "STUDENT")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + ONE_HOUR))
                .signWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(LEGACY_SECRET)), Jwts.SIG.HS512)
                .compact();

        @DisplayName("옛 키가 설정에 있는 동안 받는다")
        @Test
        void acceptedWhileTheOldSecretIsConfigured() {
            assertThat(serviceWith(LEGACY_SECRET).extractMemberId(legacyToken)).isEqualTo(7L);
        }

        @DisplayName("옛 키를 비우면 401로 거부한다")
        @Test
        void refusedOnceTheOldSecretIsBlank() {
            tokenService = serviceWith("");

            assertRefused(legacyToken, TokenExceptionCode.INVALID_TOKEN);
        }

        @DisplayName("옛 키가 있어도 새 토큰은 Ed25519로 발급한다")
        @Test
        void newTokensAreStillEd25519() {
            String token = serviceWith(LEGACY_SECRET).createToken(7L, Role.STUDENT, "jungsehui").accessToken();

            assertThat(decoded(token, 0)).contains("\"alg\":\"EdDSA\"");
        }
    }

    @Nested
    @DisplayName("다음 토큰을 401로 거부한다:")
    class Refused {

        @DisplayName("우리 kid를 달았지만 다른 키로 서명한 토큰")
        @Test
        void signedByAnotherKey() {
            assertRefused(ed25519Token(newKeyPair("Ed25519"), Ed25519KeyFile.keyId(keyPair.getPublic()), "ssa"));
        }

        @DisplayName("모르는 kid를 단 토큰")
        @Test
        void unknownKeyId() {
            KeyPair other = newKeyPair("Ed25519");

            assertRefused(ed25519Token(other, Ed25519KeyFile.keyId(other.getPublic()), "ssa"));
        }

        @DisplayName("kid가 없는 토큰")
        @Test
        void withoutKeyId() {
            assertRefused(ed25519Token(keyPair, null, "ssa"));
        }

        @DisplayName("발급자(iss)가 ssa가 아니거나 없는 토큰")
        @Test
        void anotherIssuer() {
            assertRefused(ed25519Token(keyPair, Ed25519KeyFile.keyId(keyPair.getPublic()), "someone-else"));
            assertRefused(ed25519Token(keyPair, Ed25519KeyFile.keyId(keyPair.getPublic()), null));
        }

        @DisplayName("서명이 없는 토큰 (alg: none)")
        @Test
        void unsigned() {
            assertRefused(claims("ssa").compact());
        }

        @DisplayName("공개키를 HMAC 비밀키로 써서 서명한 토큰 (알고리즘 바꿔치기)")
        @Test
        void publicKeyUsedAsHmacSecret() {
            Key hmac = Keys.hmacShaKeyFor(keyPair.getPublic().getEncoded());
            String token = claims("ssa")
                    .header().keyId(Ed25519KeyFile.keyId(keyPair.getPublic())).and()
                    .signWith(hmac)
                    .compact();

            assertRefused(token);
        }

        private void assertRefused(String token) {
            // 옛 키가 있는 설정이 더 넓게 받으므로 그쪽에서도 확인한다
            TokenServiceEd25519Test.this.assertRefused(token, TokenExceptionCode.INVALID_TOKEN);
            tokenService = serviceWith(LEGACY_SECRET);
            TokenServiceEd25519Test.this.assertRefused(token, TokenExceptionCode.INVALID_TOKEN);
        }
    }

    @DisplayName("키를 교체하면 새 키로 발급하고, 공개키가 파일에 남아 있는 동안 옛 키의 토큰도 받는다")
    @Test
    void acceptsTheOldKeyDuringRotation() {
        String oldToken = tokenService.createToken(7L, Role.STUDENT, "jungsehui").accessToken();
        KeyPair next = newKeyPair("Ed25519");
        privateKeyPath = write("next-private.pem", pem("PRIVATE KEY", next.getPrivate()));
        publicKeysPath = write("both-public.pem",
                pem("PUBLIC KEY", keyPair.getPublic()) + pem("PUBLIC KEY", next.getPublic()));

        TokenService rotated = serviceWith(null);
        String newToken = rotated.createToken(8L, Role.STUDENT, "jungsehui").accessToken();

        assertThat(rotated.extractMemberId(oldToken)).isEqualTo(7L);
        assertThat(rotated.extractMemberId(newToken)).isEqualTo(8L);
        assertThat(decoded(newToken, 0)).contains(Ed25519KeyFile.keyId(next.getPublic()));
    }

    @Nested
    @DisplayName("다음 설정이면 기동을 거부한다:")
    class RefusesToStart {

        @DisplayName("공개키가 개인키의 짝이 아니다")
        @Test
        void mismatchedPair() {
            publicKeysPath = write("other-public.pem", pem("PUBLIC KEY", newKeyPair("Ed25519").getPublic()));

            assertRefusesToStart("짝");
        }

        @DisplayName("경로를 하나만 설정했다")
        @Test
        void onlyOnePath() {
            publicKeysPath = " ";

            assertRefusesToStart("함께");
        }

        @DisplayName("파일이 없다")
        @Test
        void missingFile() {
            privateKeyPath = dir.resolve("absent.pem").toString();

            assertRefusesToStart("absent.pem");
        }

        @DisplayName("경로가 폴더다 (마운트할 파일이 없으면 Docker가 폴더를 만든다)")
        @Test
        void directoryInsteadOfFile() {
            publicKeysPath = dir.toString();

            assertRefusesToStart(dir.toString());
        }

        @DisplayName("개인키 자리에 공개키 파일을 넣었다")
        @Test
        void publicKeyAsPrivateKey() {
            privateKeyPath = publicKeysPath;

            assertRefusesToStart("PRIVATE KEY");
        }

        @DisplayName("다른 종류의 키(RSA)다. 메시지에 키 내용을 남기지 않는다")
        @Test
        void anotherKindOfKey() {
            KeyPair rsa = newKeyPair("RSA");
            privateKeyPath = write("rsa.pem", pem("PRIVATE KEY", rsa.getPrivate()));
            String keyBody = Base64.getEncoder().encodeToString(rsa.getPrivate().getEncoded());

            assertThatThrownBy(() -> serviceWith(null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Ed25519")
                    .hasMessageNotContaining(keyBody.substring(0, 20))
                    .hasNoCause();
        }

        private void assertRefusesToStart(String message) {
            assertThatThrownBy(() -> serviceWith(LEGACY_SECRET))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(message);
        }
    }

    private void assertRefused(String token, TokenExceptionCode code) {
        assertThatThrownBy(() -> tokenService.extractMemberId(token))
                .isInstanceOf(ApplicationException.class)
                .extracting("code")
                .isEqualTo(code);
    }

    private static String ed25519Token(KeyPair signer, String keyId, String issuer) {
        return claims(issuer)
                .header().keyId(keyId).and()
                .signWith(signer.getPrivate(), Jwts.SIG.EdDSA)
                .compact();
    }

    private static JwtBuilder claims(String issuer) {
        return Jwts.builder()
                .issuer(issuer).subject("1").claim("memberId", 1L).claim("role", "STUDENT")
                .expiration(new Date(System.currentTimeMillis() + ONE_HOUR));
    }

    private static String decoded(String token, int part) {
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[part]), StandardCharsets.UTF_8);
    }

    private static KeyPair newKeyPair(String algorithm) {
        try {
            return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String pem(String type, Key key) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded())
                + "\n-----END " + type + "-----\n";
    }

    private String write(String name, String content) {
        try {
            return Files.writeString(dir.resolve(name), content).toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
