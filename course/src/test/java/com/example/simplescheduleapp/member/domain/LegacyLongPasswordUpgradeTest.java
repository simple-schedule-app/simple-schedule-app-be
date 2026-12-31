package com.example.simplescheduleapp.member.domain;

import com.example.simplescheduleapp.student.domain.Student;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 레거시(무염 SHA-256) 계정의 비밀번호가 bcrypt 상한(UTF-8 72바이트)을 넘을 때.
 *
 * <p>가입 규칙(8~30자 ASCII)은 2025-04-27에 들어왔고, 그 전 가입에는 비밀번호 검증이 없었다. 그 시기
 * 계정은 한글처럼 72바이트를 넘는 비밀번호를 가질 수 있다. 맞는 비밀번호로 로그인하면 bcrypt로 승급하는데,
 * bcrypt는 그 평문을 해싱하지 못하고 예외를 던져 그 사용자만 영구히 500을 받았다.
 * 승급할 수 없는 평문이면 로그인은 성공시키고 레거시 해시를 그대로 둔다.
 */
@DisplayName("레거시 계정의 긴 비밀번호 로그인 은(는)")
class LegacyLongPasswordUpgradeTest {

    private static final String LONG_PLAIN = "가".repeat(25); // 25자, 75바이트

    private static String legacySha256Hex(String plain) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(plain.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    @DisplayName("맞는 비밀번호면 예외 없이 로그인되고, 승급하지 않아 레거시 해시가 남는다")
    @Test
    void 승급할_수_없으면_로그인만_성공한다() throws Exception {
        String storedHash = legacySha256Hex(LONG_PLAIN);
        Student member = new Student(1L, "legacyuser", new Password(storedHash), "정세희", 25, "01023420594", "학교");

        boolean upgraded = member.login(LONG_PLAIN);

        assertThat(upgraded).isFalse();
        assertThat(member.getPassword().isLegacy()).isTrue();
        assertThat(member.getPassword().getHashedPassword()).isEqualTo(storedHash);
    }
}
