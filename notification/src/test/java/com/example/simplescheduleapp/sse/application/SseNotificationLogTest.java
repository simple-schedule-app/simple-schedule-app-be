package com.example.simplescheduleapp.sse.application;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import com.example.simplescheduleapp.notification.application.event.NotificationRequest;
import com.example.simplescheduleapp.sse.application.port.out.SseClientPresence;
import com.example.simplescheduleapp.sse.application.port.out.SseMessagePublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 알림의 제목과 본문은 로그에 남지 않는다.
 *
 * <p>알림 본문에는 사람 이름, 수업 시간, 상담 내용처럼 수신자만 봐야 할 내용이 담긴다. 로그는 수신자보다
 * 훨씬 넓게 퍼지므로 누구에게 몇 건 갔는지만 남기고, 내용은 길이만 남긴다.
 */
@DisplayName("SSE 알림 로그 은(는)")
@ExtendWith(OutputCaptureExtension.class)
class SseNotificationLogTest {

    private static final Long TARGET_ID = 7L;
    private static final String TITLE = "TITLE-PRIVATE-수업변경";
    private static final String BODY = "BODY-PRIVATE-김학생 상담 내용";

    private final SseConnectionRegistry registry = new SseConnectionRegistry();
    private final SseConnectionService service =
            new SseConnectionService(mock(TaskScheduler.class), registry, mock(SseClientPresence.class));

    @DisplayName("전송 성공 로그에 제목과 본문이 없다")
    @Test
    void 성공_로그에_내용이_없다(CapturedOutput output) {
        registry.add(TARGET_ID, new SseConnection(new SseEmitter()));

        service.sendSseNotification(TARGET_ID, TITLE, BODY);

        assertThat(output.getAll()).contains("SSE 이벤트 전송 성공"); // 양성 대조
        assertThat(output.getAll()).doesNotContain("TITLE-PRIVATE").doesNotContain("BODY-PRIVATE");
    }

    @DisplayName("모든 커넥션으로 실패한 ERROR 로그에도 본문이 없다")
    @Test
    void 실패_로그에_내용이_없다(CapturedOutput output) {
        SseEmitter finished = new SseEmitter();
        finished.complete(); // 이미 끝난 emitter로 보내면 IllegalStateException이 난다
        registry.add(TARGET_ID, new SseConnection(finished));

        assertThatThrownBy(() -> service.sendSseNotification(TARGET_ID, TITLE, BODY))
                .isInstanceOf(ApplicationException.class);

        assertThat(output.getAll()).contains("모든 SSE 커넥션으로 전송 실패"); // 양성 대조
        assertThat(output.getAll()).doesNotContain("TITLE-PRIVATE").doesNotContain("BODY-PRIVATE");
    }

    @DisplayName("Redis 발행 로그에 제목과 본문이 없다")
    @Test
    void 발행_로그에_내용이_없다(CapturedOutput output) {
        SseConnectionPublisher publisher = new SseConnectionPublisher(mock(SseMessagePublisher.class));

        publisher.publishSseNotification(new NotificationRequest(1L, TARGET_ID, TITLE, BODY));

        assertThat(output.getAll()).contains("이벤트 발행"); // 양성 대조
        assertThat(output.getAll()).doesNotContain("TITLE-PRIVATE").doesNotContain("BODY-PRIVATE");
    }
}
