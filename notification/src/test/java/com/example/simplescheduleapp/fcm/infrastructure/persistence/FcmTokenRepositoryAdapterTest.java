package com.example.simplescheduleapp.fcm.infrastructure.persistence;

import com.example.simplescheduleapp.NotificationApplication;
import com.example.simplescheduleapp.fcm.domain.DuplicateFcmTokenException;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.support.ApplicationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 어댑터는 토큰 UNIQUE 위반만 {@link DuplicateFcmTokenException}으로 바꾸고, 다른 무결성 위반은 그대로 던진다.
 *
 * <p>서비스는 앞의 예외를 받으면 다시 읽어 소유자를 맞추므로, NOT NULL 같은 위반까지 바꾸면 잘못된 입력이 재시도 경로를 탄다.
 * 경합 자체는 {@code FcmTokenRegistrationPostgresTest}(PostgreSQL)가 보고, 여기서는 테스트 스키마(H2)에서의 판정을 본다.
 * 트랜잭션을 열지 않는다. 운영처럼 저장 한 번이 자기 트랜잭션에서 끝나야 한다.
 */
@DisplayName("FcmTokenRepositoryAdapter 의 save 는")
@SpringBootTest(classes = NotificationApplication.class)
class FcmTokenRepositoryAdapterTest extends ApplicationTest {

    private static final String PREFIX = "adapter-test-";

    @Autowired
    private FcmTokenRepository fcmTokenRepository;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM fcm_token WHERE fcm_token LIKE ?", PREFIX + "%");
    }

    @DisplayName("이미 있는 토큰을 새 행으로 넣으면 DuplicateFcmTokenException 을 던진다")
    @Test
    void duplicateTokenIsReportedAsDomainException() {
        fcmTokenRepository.save(new FcmToken(1L, PREFIX + "dup"));

        assertThatThrownBy(() -> fcmTokenRepository.save(new FcmToken(2L, PREFIX + "dup")))
                .isInstanceOf(DuplicateFcmTokenException.class);
    }

    @DisplayName("회원이 NULL 이면 무결성 위반을 그대로 던지고 DuplicateFcmTokenException 으로 바꾸지 않는다")
    @Test
    void otherViolationIsRethrown() {
        assertThatThrownBy(() -> fcmTokenRepository.save(new FcmToken(null, PREFIX + "no-member")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(DuplicateFcmTokenException.class);
    }
}
