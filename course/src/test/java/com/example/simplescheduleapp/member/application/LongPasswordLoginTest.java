package com.example.simplescheduleapp.member.application;

import com.example.simplescheduleapp.member.exception.MemberExceptionCode;
import com.example.simplescheduleapp.student.application.StudentService;
import com.example.simplescheduleapp.student.application.command.StudentSignUpCommand;
import com.example.simplescheduleapp.support.ApplicationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 글자 수 상한(64자) 안에 있지만 bcrypt 상한(UTF-8 72바이트)을 넘는 비밀번호.
 *
 * <p>요청 경계의 {@code @Size}는 글자 수를 센다. 한글은 한 글자가 3바이트, 이모지는 4바이트라 64자 안에서도
 * 72바이트를 넘는다. 이 입력이 bcrypt까지 내려가 예외가 나면 "있는 계정만 500"이 되어 계정 존재가 샌다.
 * 그래서 있는 계정이든 없는 계정이든 틀린 비밀번호와 같은 {@code M0}(401)이어야 한다.
 */
@DisplayName("글자 수는 짧지만 바이트가 긴 비밀번호 로그인 은(는)")
class LongPasswordLoginTest extends ApplicationTest {

    private static final String USERNAME = "longpwuser1";
    private static final String HANGUL_75_BYTES = "가".repeat(25);   // 25자, 75바이트
    private static final String EMOJI_76_BYTES = "😀".repeat(19);   // 38자(UTF-16), 76바이트

    @Autowired
    private StudentService studentService;

    @Autowired
    private MemberService memberService;

    @DisplayName("입력 전제: 두 값 모두 64자 이하이면서 72바이트를 넘는다")
    @Test
    void 입력_전제를_확인한다() {
        for (String input : new String[]{HANGUL_75_BYTES, EMOJI_76_BYTES}) {
            assertThat(input.length()).isLessThanOrEqualTo(64);
            assertThat(input.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(72);
        }
    }

    @DisplayName("있는 계정이면 틀린 비밀번호와 같은 M0이다")
    @Test
    void 있는_계정은_M0이다() {
        studentService.signUpStudent(
                new StudentSignUpCommand(USERNAME, "Password1!", "정세희", 20, "01022220001", "학교"));

        exceptionTest(() -> memberService.login(USERNAME, HANGUL_75_BYTES),
                MemberExceptionCode.INVALID_USERNAME_PASSWORD);
        exceptionTest(() -> memberService.login(USERNAME, EMOJI_76_BYTES),
                MemberExceptionCode.INVALID_USERNAME_PASSWORD);
    }

    @DisplayName("없는 계정도 같은 M0이다 (응답으로 계정 존재를 구분할 수 없다)")
    @Test
    void 없는_계정도_M0이다() {
        exceptionTest(() -> memberService.login("nosuchuser9", HANGUL_75_BYTES),
                MemberExceptionCode.INVALID_USERNAME_PASSWORD);
    }
}
