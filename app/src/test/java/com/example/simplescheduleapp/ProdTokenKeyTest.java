package com.example.simplescheduleapp;

import com.example.simplescheduleapp.common.auth.Role;
import com.example.simplescheduleapp.common.auth.TokenProperty;
import com.example.simplescheduleapp.common.auth.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 운영은 Ed25519 키 경로가 없으면 기동하지 않는다.
 *
 * <p>{@code TokenService}는 키 경로가 비어 있으면 HS512로 발급한다(로컬과 테스트용). 운영에서 경로를 빠뜨렸을 때 조용히
 * 그쪽으로 내려가면 로그인은 되는데 채팅 서버만 모든 토큰을 거부한다. 그래서 운영 설정에는 빈 기본값을 두지 않는다.
 */
@DisplayName("운영 토큰 설정은")
class ProdTokenKeyTest {

    @TempDir
    private Path dir;

    private final Map<String, Object> environmentVariables = new HashMap<>();

    @BeforeEach
    void keyFiles() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        environmentVariables.put("TOKEN_PRIVATEKEYPATH", write("PRIVATE KEY", keyPair.getPrivate()));
        environmentVariables.put("TOKEN_PUBLICKEYSPATH", write("PUBLIC KEY", keyPair.getPublic()));
        environmentVariables.put("TOKEN_SECRETKEY", Base64.getUrlEncoder().encodeToString(new byte[64]));
    }

    private String write(String type, Key key) throws IOException {
        return Files.writeString(dir.resolve(type + ".pem"), "-----BEGIN " + type + "-----\n"
                + Base64.getEncoder().encodeToString(key.getEncoded()) + "\n-----END " + type + "-----\n").toString();
    }

    private TokenService startWithProdConfiguration() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("env", environmentVariables));
        new YamlPropertySourceLoader().load("application-prod", new ClassPathResource("application-prod.yml"))
                .forEach(environment.getPropertySources()::addLast);
        return new TokenService(Binder.get(environment).bind("token", TokenProperty.class).get());
    }

    private static String headerOf(String token) {
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]));
    }

    @DisplayName("Ed25519로 발급한다. 옛 키(TOKEN_SECRETKEY)는 있어도 없어도 된다")
    @Test
    void issuesEd25519Tokens() throws IOException {
        assertThat(headerOf(startWithProdConfiguration().createToken(1L, Role.STUDENT, "jungsehui").accessToken()))
                .contains("EdDSA");

        environmentVariables.remove("TOKEN_SECRETKEY");

        assertThat(headerOf(startWithProdConfiguration().createToken(1L, Role.STUDENT, "jungsehui").accessToken()))
                .contains("EdDSA");
    }

    @DisplayName("키 경로가 하나라도 없으면 옛 키가 있어도 기동하지 않는다")
    @ParameterizedTest
    @ValueSource(strings = {"TOKEN_PRIVATEKEYPATH", "TOKEN_PUBLICKEYSPATH"})
    void refusesToStartWithoutAKeyPath(String missing) {
        environmentVariables.remove(missing);

        assertThatThrownBy(this::startWithProdConfiguration)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing);
    }
}
