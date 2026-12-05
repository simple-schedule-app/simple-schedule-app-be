package com.example.simplescheduleapp.config;

import com.example.simplescheduleapp.common.config.SchedulingRetryConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code @Scheduled} 작업은 SSE 하트비트 스케줄러가 아닌 전용 스레드에서 돈다 (전체 검토 B5).
 *
 * <p>{@code TaskScheduler} 빈이 하나뿐이면 {@code @EnableScheduling}은 그 빈을 쓴다. 그 빈이 SSE 하트비트
 * 스케줄러(5스레드)라서 아웃박스 릴레이, 정원 복구, FCM 재시도가 하트비트와 스레드를 나눠 썼다. FCM 재시도가
 * 응답을 무한정 기다리면 하트비트가 밀려 SSE 연결이 끊긴다.
 *
 * <p>컨텍스트는 실제 두 설정(SSE 스케줄러 빈을 만드는 {@link ThreadPoolConfig}, 스케줄링을 켜는
 * {@link SchedulingRetryConfig})과 시험용 {@code @Scheduled} 빈 하나로 만든다.
 */
@DisplayName("@Scheduled 작업 스레드 은(는)")
class ScheduledTaskThreadTest {

    @DisplayName("SSE 하트비트 스케줄러와 따로 돌고, 컨텍스트가 닫히면 함께 멈춘다")
    @Test
    void SSE_하트비트와_따로_돈다() throws Exception {
        Thread scheduledThread;
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ThreadPoolConfig.class, SchedulingRetryConfig.class, ScheduledProbe.class)) {
            scheduledThread = context.getBean(ScheduledProbe.class).ranOn.get(5, TimeUnit.SECONDS);

            assertThat(scheduledThread.getName())
                    .doesNotStartWith("SSE-Heartbeat-")
                    .startsWith("Scheduled-Task-");
        }

        // 빈이 아닌 스케줄러라도 컨텍스트와 함께 내려가야 한다. 살아 있으면 프로세스 종료를 막는다.
        scheduledThread.join(5_000);
        assertThat(scheduledThread.isAlive()).isFalse();
    }

    static class ScheduledProbe {

        final CompletableFuture<Thread> ranOn = new CompletableFuture<>();

        @Scheduled(fixedDelay = 60_000)
        void record() {
            ranOn.complete(Thread.currentThread());
        }
    }
}
