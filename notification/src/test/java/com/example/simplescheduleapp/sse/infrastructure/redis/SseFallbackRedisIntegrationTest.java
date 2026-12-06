package com.example.simplescheduleapp.sse.infrastructure.redis;

import com.example.simplescheduleapp.NotificationApplication;
import com.example.simplescheduleapp.fcm.application.FcmSendRequest;
import com.example.simplescheduleapp.fcm.application.FcmService;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.infrastructure.FcmMessageSender;
import com.example.simplescheduleapp.notification.application.NotificationDispatcher;
import com.example.simplescheduleapp.notification.application.event.NotificationRequest;
import com.example.simplescheduleapp.sse.application.SseConnectionPublisher;
import com.example.simplescheduleapp.sse.application.port.out.SseClientPresence;
import com.google.api.core.ApiFutures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;

import java.util.List;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 실제 Redis에서, 접속 표시는 있는데 이 인스턴스에 SSE 연결이 없으면 FCM으로 한 번 간다 (전체 검토 B10).
 *
 * <p>서버 재시작 직후와 같은 상태다. 접속 표시(TTL 30초)는 남아 있어 발행 쪽은 SSE를 고르고 Redis로 발행하는데,
 * 새 프로세스의 등록부는 비어 있다. 예전에는 구독 쪽이 로그만 남기고 끝나 알림이 사라졌다.
 *
 * <p>"한 번"은 발행 쪽 대체와 구독 쪽 대체가 겹치지 않는다는 뜻이다. 발행이 성공했으니 발행 쪽은 FCM을 부르지
 * 않고, 구독 쪽만 부른다. 이 판단은 인스턴스가 하나라는 전제 위에 있다(인스턴스가 여럿이면 연결이 없는
 * 인스턴스마다 대체가 일어난다).
 */
@DisplayName("접속 표시만 있고 SSE 연결이 없을 때 (실제 Redis) 은(는)")
@SpringBootTest(classes = NotificationApplication.class)
@TestPropertySource(properties = "spring.kafka.listener.auto-startup=false")
class SseFallbackRedisIntegrationTest {

    /** 다른 테스트와 겹치지 않는 회원. 같은 Redis 채널을 다른 테스트 컨텍스트도 구독한다. */
    private static final Long TARGET_ID = 990_001L;

    @Autowired
    private NotificationDispatcher notificationDispatcher;

    @Autowired
    private SseClientPresence sseClientPresence;

    @MockitoSpyBean
    private SseConnectionPublisher sseConnectionPublisher;

    @MockitoSpyBean
    private FcmService fcmService;

    @MockitoBean
    private FcmTokenRepository fcmTokenRepository;

    @MockitoBean
    private FcmMessageSender fcmMessageSender;

    @AfterEach
    void tearDown() {
        sseClientPresence.unsubscribeClient(TARGET_ID);
    }

    @DisplayName("SSE로 발행하고, 구독 쪽이 연결을 못 찾아 FCM으로 정확히 한 번 보낸다")
    @Test
    void FCM으로_한_번_보낸다() {
        given(fcmTokenRepository.findAllByMemberId(TARGET_ID)).willReturn(List.of(new FcmToken(TARGET_ID, "test-token")));
        given(fcmMessageSender.sendFcmNotificationAsync(any(FcmToken.class), any(), any()))
                .willReturn(ApiFutures.immediateFuture("message-id"));
        sseClientPresence.subscribeClient(TARGET_ID); // 접속 표시만 남긴다. 이 인스턴스 등록부에는 연결이 없다

        notificationDispatcher.dispatchPushNotification(new NotificationRequest(1L, TARGET_ID, "제목", "본문"));

        // 발행 쪽이 SSE를 골랐다(FCM이 발행 쪽 대체에서 온 것이 아님을 보인다)
        verify(sseConnectionPublisher).publishSseNotification(any(NotificationRequest.class));
        // 구독 쪽 대체로 한 번 가고, 0.5초 동안 더 가지 않는다
        await().atMost(Duration.ofSeconds(10)).during(Duration.ofMillis(500)).untilAsserted(() ->
                verify(fcmService, times(1)).sendFcmNotification(
                        argThat((FcmSendRequest request) -> TARGET_ID.equals(request.targetId()))));
    }
}
