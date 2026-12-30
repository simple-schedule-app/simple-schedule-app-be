package com.example.simplescheduleapp;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GeekChat이 {@code account}를 직접 읽는 조회가 SSA의 마이그레이션을 모두 적용한 스키마에서 도는지 본다.
 *
 * <p>GeekChat은 다른 빌드라서 여기서 컬럼 이름을 바꿔도 그쪽 테스트는 통과하고, 운영에서 GeekChat이 기동하지 못한다.
 * 조회문은 {@code SsaAccountRepositoryAdapter}의 것을 그대로 옮겼다. 이 테스트가 깨지면 두 곳을 함께 고친다.
 * Docker가 필요하다.
 */
@Testcontainers
class GeekChatAccountQueryTest {

    private static final String QUERY =
            "SELECT EXISTS (SELECT 1 FROM ssa.account WHERE username = ? AND id IS DISTINCT FROM CAST(? AS bigint))";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    @DisplayName("다른 계정의 로그인 아이디만 찾는다")
    void 다른_계정의_로그인_아이디만_찾는다() {
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
                .schemas("ssa").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO ssa.account (id, username, status, created_at, updated_at) VALUES (1, 'daeun', 'ACTIVE', now(), now())");

        assertThat(jdbc.queryForObject(QUERY, Boolean.class, "daeun", 2L)).isTrue();
        assertThat(jdbc.queryForObject(QUERY, Boolean.class, "daeun", null)).isTrue();
        assertThat(jdbc.queryForObject(QUERY, Boolean.class, "daeun", 1L)).isFalse();
        assertThat(jdbc.queryForObject(QUERY, Boolean.class, "nobody", 1L)).isFalse();
    }
}
