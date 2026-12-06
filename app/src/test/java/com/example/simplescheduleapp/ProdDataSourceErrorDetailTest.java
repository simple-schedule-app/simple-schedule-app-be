package com.example.simplescheduleapp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 운영 PostgreSQL 드라이버는 서버 오류의 Detail을 예외 문구에 넣지 않는다.
 *
 * <p>UNIQUE 위반의 Detail은 {@code Key (fcm_token)=(...) already exists}처럼 값을 그대로 담는다. Hibernate가 이 문구를
 * 로그로 남기므로 기기 토큰 같은 값이 운영 로그에 찍힌다. 드라이버 속성 {@code logServerErrorDetail=false}가 Detail을 뺀다.
 * 실제로 빠지는지는 {@code FcmTokenRegistrationPostgresTest}가 같은 속성으로 확인하고, 여기서는 운영 설정에 그 속성이 있는지 고정한다.
 */
@DisplayName("운영 데이터소스는")
class ProdDataSourceErrorDetailTest {

    private static Object prodProperty(String name) throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application-prod", new ClassPathResource("application-prod.yml"));
        return sources.stream()
                .map(source -> source.getProperty(name))
                .filter(value -> value != null)
                .findFirst()
                .orElse(null);
    }

    @DisplayName("서버 오류의 Detail(제약 위반 값)을 예외 문구에 넣지 않는다")
    @Test
    void omitsServerErrorDetail() throws IOException {
        assertThat(prodProperty("spring.datasource.hikari.data-source-properties.logServerErrorDetail"))
                .hasToString("false");
    }
}
