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
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 등록이 풀린 토큰을 발송 쪽이 지우므로(2단계), 등록이 읽은 행이 저장하기 전에 사라질 수 있다.
 * 그때도 등록은 다시 읽고 끝나야 한다. 그대로 두면 등록 API가 500을 낸다.
 */
@DisplayName("다른 회원으로 옮기는 사이 토큰 행이 지워지면")
@SpringBootTest(classes = NotificationApplication.class)
class FcmTokenDeletedWhileReassigningTest extends ApplicationTest {

    private static final String TOKEN = "deleted-while-reassigning";

    @Autowired
    private FcmTokenRepository fcmTokenRepository;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM fcm_token WHERE fcm_token = ?", TOKEN);
    }

    @DisplayName("save 는 다시 읽으라는 DuplicateFcmTokenException 을 던지고, 행을 되살리지 않는다")
    @Test
    void reportsTheLostRace() {
        FcmToken read = fcmTokenRepository.save(new FcmToken(1L, TOKEN));
        fcmTokenRepository.deleteByFcmToken(TOKEN);

        assertThatThrownBy(() -> fcmTokenRepository.save(read.reassignTo(2L)))
                .isInstanceOf(DuplicateFcmTokenException.class);
        assertThat(fcmTokenRepository.findByFcmToken(TOKEN)).isEmpty();
    }
}
