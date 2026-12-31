package com.example.simplescheduleapp.sse.application;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import com.example.simplescheduleapp.sse.application.port.out.SseDeliveryFallback;
import com.example.simplescheduleapp.sse.exception.SseExceptionCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Redis로 받은 알림을 이 인스턴스의 SSE 연결로 전달하고, 전달하지 못하면 대체 경로로 넘긴다 (전체 검토 B10).
 *
 * <h2>왜 필요한가</h2>
 * 발행 쪽({@code NotificationDispatcher})은 접속 표시(presence)만 보고 SSE를 고른다. 접속 표시는 TTL 30초라
 * 서버 재시작 직후나 연결이 막 끊긴 뒤에도 남는다. 그때 이 인스턴스에 연결이 없거나({@code SSE_NOT_FOUND}) 모든
 * 연결로 쓰기에 실패하면({@code SSE_SEND_FAILED}), 예전에는 구독 쪽이 로그만 남겨 알림이 SSE로도 FCM으로도 가지
 * 않았다. 발행 쪽 대체는 Redis 발행이 실패할 때만 돈다.
 *
 * <h2>중복 전송</h2>
 * 발행 쪽 대체와 여기 대체는 보통 겹치지 않는다. 발행이 성공해야 여기까지 오기 때문이다. 겹치는 경우는 Redis가
 * 메시지를 받았는데 발행 응답만 실패한 때뿐이다.
 *
 * <h2>단일 인스턴스 전제</h2>
 * 모든 인스턴스가 같은 채널({@code sse-notification})을 구독한다. 인스턴스가 여럿이면 연결이 없는 인스턴스마다
 * {@code SSE_NOT_FOUND}가 나서 대체 전송이 인스턴스 수만큼 겹친다. 여러 대로 늘리기 전에 회원별 채널처럼
 * 연결을 가진 인스턴스만 받는 방식으로 바꿔야 한다.
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class SseNotificationDeliveryService {

    private final SseConnectionService sseConnectionService;
    private final SseDeliveryFallback sseDeliveryFallback;

    /**
     * SSE로 보내고, 이 인스턴스에서 전달하지 못했으면 대체 경로로 한 번 보낸다. 대체 경로의 실패는 삼키지 않고 던진다.
     */
    public void deliver(Long senderId, Long targetId, String title, String body) {
        try {
            sseConnectionService.sendSseNotification(targetId, title, body);
        } catch (ApplicationException e) {
            if (!isUndelivered(e)) {
                throw e;
            }
            log.warn("SSE로 전달하지 못해 대체 경로로 보낸다 - targetId: {}, 사유: {}", targetId, e.getCode().getCode());
            sseDeliveryFallback.deliver(senderId, targetId, title, body);
        }
    }

    private static boolean isUndelivered(ApplicationException e) {
        return e.getCode() == SseExceptionCode.SSE_NOT_FOUND || e.getCode() == SseExceptionCode.SSE_SEND_FAILED;
    }
}
