package com.example.simplescheduleapp.member.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * bcrypt가 받을 수 있는 길이(72바이트)를 넘는 평문은 예외가 아니라 "불일치"다.
 *
 * <p>요청 경계의 {@code @Size}는 글자 수를 센다. 한글처럼 한 글자가 3바이트인 입력은 64자 안에서도
 * 72바이트를 넘는다. 그 입력이 여기서 예외를 던지면 다시 "있는 계정만 500"이 되어 계정이 새므로,
 * 도메인에서도 예외 없이 false로 끝내야 한다.
 */
@DisplayName("비밀번호 대조(긴 입력) 은(는)")
class PasswordLongInputTest {

    @DisplayName("72바이트를 넘는 평문은 bcrypt 해시와 대조해도 예외 없이 불일치다")
    @Test
    void 바이트_상한을_넘는_평문은_불일치다() {
        Password stored = Password.hashPassword("Password1!");
        String overLimit = "가".repeat(25); // 25자, UTF-8 75바이트

        assertThat(stored.match(overLimit)).isFalse();
    }

    @DisplayName("상한 안의 올바른 평문은 그대로 일치한다 (양성 대조)")
    @Test
    void 올바른_평문은_일치한다() {
        Password stored = Password.hashPassword("Password1!");

        assertThat(stored.match("Password1!")).isTrue();
    }
}
