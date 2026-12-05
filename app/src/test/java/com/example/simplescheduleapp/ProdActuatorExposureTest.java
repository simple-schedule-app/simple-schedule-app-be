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
 * 운영 프로파일은 actuator 중 health만 노출한다.
 *
 * <p>기본 설정(application.yml)은 health, info, metrics, prometheus를 연다. 운영이 이것을 그대로 물려받으면
 * nginx가 {@code /}를 앱으로 넘기므로 {@code /actuator/metrics} 같은 내부 지표가 바깥에 열린다.
 * 운영 프로파일 전체를 띄우려면 DB와 FCM 키가 필요해, 여기서는 운영 설정 파일의 값을 직접 읽어 고정한다.
 */
@DisplayName("운영 프로파일의 actuator 노출은")
class ProdActuatorExposureTest {

    private static Object prodProperty(String name) throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application-prod", new ClassPathResource("application-prod.yml"));
        return sources.stream()
                .map(source -> source.getProperty(name))
                .filter(value -> value != null)
                .findFirst()
                .orElse(null);
    }

    @DisplayName("health 하나만 웹으로 연다")
    @Test
    void exposesOnlyHealth() throws IOException {
        assertThat(prodProperty("management.endpoints.web.exposure.include")).hasToString("health");
    }

    @DisplayName("health의 세부 정보는 보여 주지 않는다")
    @Test
    void hidesHealthDetails() throws IOException {
        assertThat(prodProperty("management.endpoint.health.show-details")).hasToString("never");
    }
}
