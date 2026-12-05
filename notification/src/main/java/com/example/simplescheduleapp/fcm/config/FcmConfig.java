package com.example.simplescheduleapp.fcm.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ResourceUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

// 테스트 프로파일에서는 실제 Firebase 초기화를 하지 않는다.
// (테스트는 FirebaseMessaging을 @MockitoBean으로 주입하므로 실제 서비스 계정 JSON이 불필요 → CI에서도 동작)
@Profile("!test")
@Slf4j
@RequiredArgsConstructor
@Configuration
public class FcmConfig {

    /**
     * 전송 하나가 HTTP에서 기다릴 수 있는 최대는 연결, 쓰기, 읽기의 합(20초)이다. 쓰기와 읽기 대기는 차례로 걸린다
     * ({@code ApacheHttp2Request}). FCM 재시도의 응답 대기 상한({@code NotificationRetryService.SEND_TIMEOUT}, 25초)은
     * 이 합보다 길어야 HTTP 계층이 먼저 실패를 낸다. 하나를 바꾸면 다른 쪽도 맞춘다.
     */
    private static final int HTTP_CONNECT_TIMEOUT_MILLIS = 5_000;
    private static final int HTTP_WRITE_TIMEOUT_MILLIS = 5_000;
    private static final int HTTP_READ_TIMEOUT_MILLIS = 10_000;

    private final ResourceLoader resourceLoader;

    @Value("${fcm.key.json}")
    private String FCM_KEY_JSON;

    @Value("${fcm.key.url}")
    private String FCM_KEY_URL;

    @Bean
    public FirebaseApp firebaseApp() {
        try {
            if (!FirebaseApp.getApps().isEmpty()) {
                return FirebaseApp.getInstance();
            }

            try (InputStream credentialStream = loadCredentialResource().getInputStream()) {
                FirebaseOptions options = firebaseOptions(
                        GoogleCredentials.fromStream(credentialStream).createScoped(List.of(FCM_KEY_URL)));
                log.info("Firebase application has been initialized from {}", FCM_KEY_JSON);
                return FirebaseApp.initializeApp(options);
            }
        } catch (IOException e) {
            // 원인 스택을 보존해서 재던진다 (기존 코드는 메시지만 남기고 원인을 버렸음)
            throw new IllegalStateException("Failed to initialize FirebaseApp from " + FCM_KEY_JSON, e);
        }
    }

    /**
     * FCM HTTP 호출의 타임아웃(전체 검토 B5). 정하지 않으면 0이고, firebase-admin 9.11.0의 기본 전송
     * ({@code ApacheHttp2Request})은 읽기 타임아웃이 0 이하면 응답을 시간 제한 없이 기다린다. FCM이 응답하지 않으면
     * 전송 스레드와 재시도 작업(행 락을 쥔 트랜잭션)이 끝나지 않는다.
     */
    static FirebaseOptions firebaseOptions(GoogleCredentials credentials) {
        return FirebaseOptions.builder()
                .setCredentials(credentials)
                .setConnectTimeout(HTTP_CONNECT_TIMEOUT_MILLIS)
                .setReadTimeout(HTTP_READ_TIMEOUT_MILLIS)
                .setWriteTimeout(HTTP_WRITE_TIMEOUT_MILLIS)
                .build();
    }

    /**
     * FCM 서비스 계정 키 위치를 해석한다.
     * 접두사가 있으면(classpath:/file: 등) 그대로, 절대경로면 file:, 그 외에는 classpath:로 간주한다.
     * → 로컬(클래스패스 JSON)과 컨테이너(마운트된 절대경로) 모두 코드 변경 없이 동작한다.
     */
    private Resource loadCredentialResource() {
        String location = FCM_KEY_JSON;
        if (!location.contains(":")) {
            location = location.startsWith("/")
                    ? ResourceUtils.FILE_URL_PREFIX + location
                    : ResourceUtils.CLASSPATH_URL_PREFIX + location;
        }
        return resourceLoader.getResource(location);
    }

    @Bean
    public FirebaseMessaging firebaseMessaging(FirebaseApp firebaseApp) {
        return FirebaseMessaging.getInstance(firebaseApp);
    }
}
