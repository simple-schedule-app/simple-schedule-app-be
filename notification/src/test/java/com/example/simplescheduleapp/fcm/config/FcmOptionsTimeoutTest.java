package com.example.simplescheduleapp.fcm.config;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FCM HTTP 호출에는 연결, 읽기, 쓰기 타임아웃이 있다 (전체 검토 B5).
 *
 * <p>{@code FirebaseOptions}는 타임아웃을 정하지 않으면 0이고, SDK는 그 값을 HTTP 요청에 그대로 넣는다
 * ({@code FirebaseRequestInitializer.TimeoutInitializer}). firebase-admin 9.11.0의 기본 전송
 * ({@code ApacheHttp2Request})은 읽기 타임아웃이 0 이하면 응답을 시간 제한 없이 기다린다({@code Future.get()}).
 * FCM이 응답하지 않으면 전송 스레드와 재시도 작업이 끝나지 않는다.
 */
@DisplayName("Firebase 옵션 은(는)")
class FcmOptionsTimeoutTest {

    private static final int UPPER_BOUND_MILLIS = 30_000;

    @DisplayName("연결, 읽기, 쓰기 타임아웃이 모두 0보다 크고 30초 이하다")
    @Test
    void HTTP_타임아웃을_둔다() {
        FirebaseOptions options = FcmConfig.firebaseOptions(
                GoogleCredentials.create(new AccessToken("test-only-not-a-token", null)));

        assertThat(options.getConnectTimeout()).isPositive().isLessThanOrEqualTo(UPPER_BOUND_MILLIS);
        assertThat(options.getReadTimeout()).isPositive().isLessThanOrEqualTo(UPPER_BOUND_MILLIS);
        assertThat(options.getWriteTimeout()).isPositive().isLessThanOrEqualTo(UPPER_BOUND_MILLIS);
    }
}
