package com.example.simplescheduleapp;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V6: FCM 기기 토큰은 토큰 하나에 행 하나 (docs/plans/fcm-token-registration.md 4.4).
 *
 * <p>운영처럼 V5까지 적용된 스키마에 중복과 NULL 행이 이미 있고, 그 위에 V6가 돈다. 시드를 버전 사이에 넣어야 해서
 * Flyway API를 직접 쓴다(AccountMigrationTest와 같은 방식). Docker가 필요하다.
 */
@Testcontainers
class FcmTokenMigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    @DisplayName("NULL이나 빈 토큰 행은 지우고 같은 토큰은 가장 최근 행 하나만 남긴 뒤 토큰 UNIQUE와 NOT NULL을 건다")
    void 중복_정리와_제약() {
        DataSource dataSource = newDatabase("fcm_dedup");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        flyway(dataSource).target("5").load().migrate();

        // 같은 토큰을 회원 100이 두 번, 이어서 회원 200이 등록(기기에서 계정을 바꿈). 마지막 등록자가 남아야 한다
        insertToken(jdbc, 1, "shared", 100L);
        insertToken(jdbc, 2, "shared", 100L);
        insertToken(jdbc, 3, "shared", 200L);
        // 한 회원의 기기 둘은 둘 다 남는다
        insertToken(jdbc, 4, "phone", 300L);
        insertToken(jdbc, 5, "tablet", 300L);
        // 쓸 수 없는 행
        insertToken(jdbc, 6, null, 300L);
        insertToken(jdbc, 7, "orphan", null);
        // 빈 토큰은 보낼 수 없고, 남겨 두면 UNIQUE 하나를 여러 회원이 나눠 갖는다
        insertToken(jdbc, 8, "", 300L);
        insertToken(jdbc, 9, "   ", 400L);
        insertToken(jdbc, 10, "\t\n", 500L);

        flyway(dataSource).load().migrate();

        assertThat(jdbc.queryForList(
                "SELECT fcm_id || ':' || fcm_token || ':' || member_id FROM fcm_token ORDER BY fcm_id", String.class))
                .containsExactly("3:shared:200", "4:phone:300", "5:tablet:300");

        assertThatThrownBy(() -> insertToken(jdbc, 11, "phone", 400L)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> insertToken(jdbc, 12, null, 400L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertToken(jdbc, 13, "laptop", null)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'fcm_token' ORDER BY indexname", String.class))
                .contains("idx_fcm_token_member_id", "uk_fcm_token_fcm_token");
    }

    @Test
    @DisplayName("실패 알림에 토큰 자리를 NULL 허용으로 더해 기존 행은 그대로 둔다(토큰별 재시도는 2단계)")
    void 실패_알림_토큰_컬럼() {
        DataSource dataSource = newDatabase("fcm_failed_column");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        flyway(dataSource).load().migrate();

        List<String> column = jdbc.queryForList("""
                SELECT data_type || ':' || character_maximum_length || ':' || is_nullable
                FROM information_schema.columns
                WHERE table_name = 'failed_notification' AND column_name = 'fcm_token'""", String.class);
        assertThat(column).containsExactly("character varying:255:YES");
    }

    private static void insertToken(JdbcTemplate jdbc, long id, String token, Long memberId) {
        jdbc.update("INSERT INTO fcm_token (fcm_id, fcm_token, member_id) VALUES (?, ?, ?)", id, token, memberId);
    }

    private static DataSource newDatabase(String name) {
        new JdbcTemplate(dataSource(POSTGRES.getJdbcUrl())).execute("CREATE DATABASE " + name);
        return dataSource(POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + name));
    }

    private static DataSource dataSource(String url) {
        return new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flyway(DataSource dataSource) {
        return Flyway.configure().dataSource(dataSource).locations("classpath:db/migration");
    }
}
