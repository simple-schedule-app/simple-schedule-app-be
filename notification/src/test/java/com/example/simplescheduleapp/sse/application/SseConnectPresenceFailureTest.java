package com.example.simplescheduleapp.sse.application;

import com.example.simplescheduleapp.sse.application.port.out.SseClientPresence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 접속 표시(Redis)를 남기지 못한 SSE 연결은 받지 않는다 (전체 검토, SSE 유령 연결).
 *
 * <p>{@code connect()}는 커넥션을 등록부에 넣은 뒤 접속 표시를 남긴다. 접속 표시가 Redis 장애로 실패하면
 * 예외가 컨트롤러로 올라가 emitter는 클라이언트에 돌아가지 않는다. 그런데 등록부에는 그 커넥션이 남았다.
 * 그러면 알림이 아무도 읽지 않는 emitter로 "전달 성공" 처리되어 사라지고, 그 커넥션은 끝날 계기가 없어
 * 등록부에서 빠지지 않는다.
 */
@DisplayName("SSE 연결 중 접속 표시 실패 은(는)")
class SseConnectPresenceFailureTest {

    private static final Long MEMBER_ID = 7L;

    private final SseConnectionRegistry registry = new SseConnectionRegistry();
    private final SseClientPresence presence = mock(SseClientPresence.class);
    private final TaskScheduler taskScheduler = mock(TaskScheduler.class);
    private final SseConnectionService service = new SseConnectionService(taskScheduler, registry, presence);

    @DisplayName("새 커넥션을 등록부에 남기지 않고 예외를 그대로 던진다")
    @Test
    void 새_커넥션을_남기지_않는다() {
        willThrow(new RedisConnectionFailureException("redis down")).given(presence).subscribeClient(MEMBER_ID);

        assertThatThrownBy(() -> service.connect(MEMBER_ID)).isInstanceOf(RedisConnectionFailureException.class);

        assertThat(registry.connectionsOf(MEMBER_ID)).isEmpty();
        verifyNoInteractions(taskScheduler); // 하트비트도 시작하지 않는다
    }

    @DisplayName("이미 붙어 있던 커넥션과 그 접속 표시는 그대로 둔다")
    @Test
    void 기존_커넥션은_그대로_둔다() {
        SseConnection existing = new SseConnection(new SseEmitter());
        registry.add(MEMBER_ID, existing);
        willThrow(new RedisConnectionFailureException("redis down")).given(presence).subscribeClient(MEMBER_ID);

        assertThatThrownBy(() -> service.connect(MEMBER_ID)).isInstanceOf(RedisConnectionFailureException.class);

        assertThat(registry.connectionsOf(MEMBER_ID)).containsExactly(existing);
        verify(presence, never()).unsubscribeClient(MEMBER_ID);
    }

    @DisplayName("접속 표시가 성공하면 커넥션이 등록된다 (양성 대조)")
    @Test
    void 접속_표시가_되면_등록된다() {
        service.connect(MEMBER_ID);

        assertThat(registry.connectionsOf(MEMBER_ID)).hasSize(1);
    }
}
