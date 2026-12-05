package com.example.simplescheduleapp.sse.application;

import com.example.simplescheduleapp.sse.application.port.out.SseClientPresence;
import com.example.simplescheduleapp.sse.application.port.out.SseDeliveryFallback;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Redis로 받은 알림을 이 인스턴스에서 SSE로 전달하지 못하면 대체 경로로 보낸다 (전체 검토 B10).
 *
 * <p>발행 쪽은 접속 표시(presence)만 보고 SSE를 고른다. 접속 표시는 TTL 30초라 서버 재시작 직후나 연결이 막
 * 끊긴 뒤에도 남는다. 그때 구독 쪽이 연결을 못 찾거나 모든 연결로 쓰기에 실패하면, 예전에는 로그만 남기고 끝나
 * 알림이 SSE로도 FCM으로도 가지 않았다.
 */
@DisplayName("SSE 알림 전달 은(는)")
class SseNotificationDeliveryServiceTest {

    private static final Long SENDER_ID = 1L;
    private static final Long TARGET_ID = 7L;
    private static final String TITLE = "제목";
    private static final String BODY = "본문";

    private final SseConnectionRegistry registry = new SseConnectionRegistry();
    private final SseDeliveryFallback fallback = mock(SseDeliveryFallback.class);
    private final SseNotificationDeliveryService service = new SseNotificationDeliveryService(
            new SseConnectionService(mock(TaskScheduler.class), registry, mock(SseClientPresence.class)), fallback);

    @DisplayName("이 인스턴스에 그 회원의 연결이 없으면 대체 경로로 한 번 보낸다")
    @Test
    void 연결이_없으면_대체_경로로_보낸다() {
        service.deliver(SENDER_ID, TARGET_ID, TITLE, BODY);

        verify(fallback).deliver(SENDER_ID, TARGET_ID, TITLE, BODY);
    }

    @DisplayName("연결이 모두 끝나 있어 아무 데도 쓰지 못하면 대체 경로로 한 번 보낸다")
    @Test
    void 모든_연결로_실패하면_대체_경로로_보낸다() {
        SseEmitter finished = new SseEmitter();
        finished.complete(); // 이미 끝난 emitter로 보내면 IllegalStateException이 난다
        registry.add(TARGET_ID, new SseConnection(finished));

        service.deliver(SENDER_ID, TARGET_ID, TITLE, BODY);

        verify(fallback).deliver(SENDER_ID, TARGET_ID, TITLE, BODY);
    }

    @DisplayName("SSE로 전달했으면 대체 경로로 보내지 않는다. 같은 연결이 끝나면 그때는 보낸다(양성 대조)")
    @Test
    void 전달했으면_대체_경로로_보내지_않는다() {
        SseEmitter live = new SseEmitter();
        registry.add(TARGET_ID, new SseConnection(live));

        service.deliver(SENDER_ID, TARGET_ID, TITLE, BODY);

        verify(fallback, never()).deliver(anyLong(), anyLong(), any(), any());

        // 양성 대조: 같은 준비에서 연결만 끝내면 대체 경로가 불린다. 위의 "안 불림"이 배선 누락 때문이 아님을 보인다.
        live.complete();
        service.deliver(SENDER_ID, TARGET_ID, TITLE, BODY);

        verify(fallback).deliver(SENDER_ID, TARGET_ID, TITLE, BODY);
    }
}
