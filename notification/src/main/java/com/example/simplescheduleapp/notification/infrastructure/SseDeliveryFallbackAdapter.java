package com.example.simplescheduleapp.notification.infrastructure;

import com.example.simplescheduleapp.fcm.application.FcmSendRequest;
import com.example.simplescheduleapp.fcm.application.FcmService;
import com.example.simplescheduleapp.sse.application.port.out.SseDeliveryFallback;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * sse의 {@link SseDeliveryFallback} 포트 구현: SSE로 전달하지 못한 알림을 FCM으로 보낸다 (전체 검토 B10).
 *
 * <p>{@link FcmFailureRecorderAdapter}와 같은 자리에 둔다. 대체 경로를 무엇으로 할지는 notification 코어의
 * 정책이고, sse는 FCM을 모른 채 포트만 부른다. 발행 쪽 대체({@code NotificationDispatcher})와 같은
 * {@link FcmService#sendFcmNotification} 경로를 써서 FCM 실패 기록 방식도 같다.
 */
@RequiredArgsConstructor
@Component
public class SseDeliveryFallbackAdapter implements SseDeliveryFallback {

    private final FcmService fcmService;

    @Override
    public void deliver(Long senderId, Long targetId, String title, String body) {
        fcmService.sendFcmNotification(new FcmSendRequest(senderId, targetId, title, body));
    }
}
