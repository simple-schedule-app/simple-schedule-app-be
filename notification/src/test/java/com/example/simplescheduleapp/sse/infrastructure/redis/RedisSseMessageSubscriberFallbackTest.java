package com.example.simplescheduleapp.sse.infrastructure.redis;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import com.example.simplescheduleapp.fcm.exception.FcmTokenExceptionCode;
import com.example.simplescheduleapp.sse.application.SseConnectionRegistry;
import com.example.simplescheduleapp.sse.application.SseConnectionService;
import com.example.simplescheduleapp.sse.application.SseNotificationDeliveryService;
import com.example.simplescheduleapp.sse.application.port.out.SseClientPresence;
import com.example.simplescheduleapp.sse.application.port.out.SseDeliveryFallback;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.scheduling.TaskScheduler;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Redis 리스너 경계에서 B10 대체 경로가 어떻게 끝나는가 (전체 검토 B10).
 *
 * <p>이 리스너는 Redis 리스너 컨테이너 스레드에서 돈다. 여기서 예외가 새면 컨테이너가 처리하고 알림은
 * 사라진다. 그래서 어떤 실패든 이 경계에서 한 번 ERROR로 남기고 끝낸다.
 */
@DisplayName("Redis SSE 구독자 은(는)")
@ExtendWith(OutputCaptureExtension.class)
class RedisSseMessageSubscriberFallbackTest {

    private static final byte[] CHANNEL = RedisChannels.SSE_NOTIFICATION.getBytes(StandardCharsets.UTF_8);
    private static final Long TARGET_ID = 7L;

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final SseDeliveryFallback fallback = mock(SseDeliveryFallback.class);
    private final RedisSseMessageSubscriber subscriber = new RedisSseMessageSubscriber(
            objectMapper,
            new SseNotificationDeliveryService(
                    new SseConnectionService(mock(TaskScheduler.class), new SseConnectionRegistry(),
                            mock(SseClientPresence.class)),
                    fallback));

    private static DefaultMessage message(String json) {
        return new DefaultMessage(CHANNEL, json.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 이 테스트 스레드가 남긴 ERROR 줄만 고른다. 같은 JVM의 다른 스레드(캐시된 컨텍스트의 리스너, 스케줄 작업)가 찍는
     * ERROR는 세지 않고, 이 경로에서 ERROR가 두 번 찍히는 회귀는 잡는다. Boot 기본 로그 패턴은 스레드 이름을 앞에서
     * 잘라 15자만 남기므로 끝 15자로 맞춘다.
     */
    private static List<String> errorLinesOfThisThread(CapturedOutput output) {
        String thread = Thread.currentThread().getName();
        String threadTag = (thread.length() > 15 ? thread.substring(thread.length() - 15) : thread) + "]";
        return output.getAll().lines()
                .filter(line -> line.contains(" ERROR ") && line.contains(threadTag))
                .toList();
    }

    @DisplayName("읽을 수 없는 메시지는 대체 경로로 보내지 않고 ERROR 한 줄로 끝난다")
    @Test
    void 깨진_메시지는_대체하지_않는다(CapturedOutput output) {
        assertThatCode(() -> subscriber.onMessage(message("{ not json"), CHANNEL)).doesNotThrowAnyException();

        verify(fallback, never()).deliver(anyLong(), anyLong(), any(), any());
        assertThat(errorLinesOfThisThread(output)).singleElement(as(STRING))
                .contains("Redis 메시지 처리 실패");
    }

    @DisplayName("대체 경로가 실패해도(FCM 토큰 없음) 예외가 리스너 스레드로 새지 않고 ERROR 한 줄로 끝난다")
    @Test
    void 대체_경로_실패가_새지_않는다(CapturedOutput output) {
        willThrow(new ApplicationException(FcmTokenExceptionCode.FCM_TOKEN_NOT_FOUND))
                .given(fallback).deliver(1L, TARGET_ID, "제목", "본문");

        assertThatCode(() -> subscriber.onMessage(message(
                "{\"senderId\":1,\"targetId\":7,\"title\":\"제목\",\"body\":\"본문\"}"), CHANNEL))
                .doesNotThrowAnyException();

        verify(fallback).deliver(1L, TARGET_ID, "제목", "본문");
        assertThat(errorLinesOfThisThread(output)).singleElement(as(STRING))
                .contains("Redis 메시지 처리 실패")
                .contains("ApplicationException");
    }
}
