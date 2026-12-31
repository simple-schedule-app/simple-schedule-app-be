package com.example.simplescheduleapp;

import com.example.simplescheduleapp.fcm.application.FcmService;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.google.firebase.messaging.FirebaseMessaging;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 기기 토큰 등록의 동시성을 운영과 같은 PostgreSQL에서 확인한다 (docs/plans/fcm-token-registration.md 4.2, D2(a)).
 *
 * <p>스레드를 여럿 띄워 우연히 부딪히길 기다리지 않는다. 한 연결이 같은 토큰을 넣고 커밋하지 않은 채 잡고 있으면
 * 등록 요청의 INSERT는 UNIQUE 인덱스에서 기다린다. 그때 먼저 연결을 커밋하면 등록 요청은 매번 UNIQUE 위반을 받고,
 * 다시 읽어 소유자를 맞추는 경로를 탄다. Docker가 필요하다.
 */
@Testcontainers
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@EmbeddedKafka(partitions = 1)
@TestPropertySource(properties = {
        "spring.kafka.producer.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.consumer.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db/migration",
        "spring.jpa.hibernate.ddl-auto=validate",
        // 운영(application-prod.yml)과 같은 드라이버 속성. 위반 로그에 토큰 값이 남지 않는지 여기서 확인한다.
        "spring.datasource.hikari.data-source-properties.logServerErrorDetail=false"
})
class FcmTokenRegistrationPostgresTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void dialect(DynamicPropertyRegistry registry) {
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
    }

    // FcmConfig(@Profile("!test"))가 test에선 FirebaseMessaging을 만들지 않으므로 모킹
    @MockitoBean
    private FirebaseMessaging firebaseMessaging;

    @Autowired
    private FcmService fcmService;
    @Autowired
    private FcmTokenRepository fcmTokenRepository;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("같은 토큰을 먼저 넣은 쪽이 커밋하면, 기다리던 등록은 UNIQUE 위반 뒤 다시 읽어 그 행의 회원만 옮긴다. 위반 로그에 토큰 값은 없다")
    void 동시_등록에_진_쪽이_회원을_옮긴다(CapturedOutput output) throws Exception {
        String token = "race-token";
        CompletableFuture<Void> second;
        try (Connection first = dataSource.getConnection()) {
            first.setAutoCommit(false);
            try (PreparedStatement insert = first.prepareStatement(
                    "INSERT INTO fcm_token (fcm_token, member_id) VALUES (?, ?)")) {
                insert.setString(1, token);
                insert.setLong(2, 1L);
                insert.executeUpdate();
            }

            second = CompletableFuture.runAsync(() -> fcmService.addFcmToken(2L, token));
            awaitOneSessionWaitingOnLock();
            first.commit();
        }
        second.get(10, TimeUnit.SECONDS);

        assertThat(jdbc.queryForList("SELECT member_id FROM fcm_token WHERE fcm_token = ?", Long.class, token))
                .containsExactly(2L);
        // 위반이 실제로 로그에 남았는지 먼저 본다(양성 대조). 그래야 아래의 "토큰 없음"이 로그가 아예 없어서 통과하는 게 아니다.
        assertThat(output.getAll()).contains("uk_fcm_token_fcm_token");
        assertThat(output.getAll()).doesNotContain(token);
    }

    @Test
    @DisplayName("한 회원의 기기 둘은 둘 다 남고, 같은 토큰을 다시 보내도 행이 늘지 않는다")
    void 회원당_여러_기기() {
        fcmService.addFcmToken(30L, "phone-30");
        fcmService.addFcmToken(30L, "tablet-30");
        fcmService.addFcmToken(30L, "phone-30");

        assertThat(fcmTokenRepository.findAllByMemberId(30L))
                .extracting(FcmToken::getFcmToken)
                .containsExactlyInAnyOrder("phone-30", "tablet-30");
    }

    private void awaitOneSessionWaitingOnLock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
                    Integer.class);
            if (waiting != null && waiting >= 1) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("등록 요청이 UNIQUE 인덱스에서 기다리는 상태가 되지 않았다");
    }
}
