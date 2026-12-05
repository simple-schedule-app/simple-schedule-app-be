package com.example.simplescheduleapp.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * 스케줄링·재시도 전역 활성화 (ADR-0003 Stage 2).
 * <p>
 * course(OutboxRelayScheduler, @Retryable)와 notification(NotificationRetryScheduler)이 각각
 * 필요로 하던 {@code @EnableScheduling}과 재시도 활성화를 공유 모듈 common에 단일 정의한다.
 * 재시도는 Boot 4에서 spring-retry({@code @EnableRetry})가 빠져 Framework 7 네이티브
 * {@code @EnableResilientMethods}로 바뀌었다(ADR-0003 Stage 3).
 * 두 모듈이 독립 Gradle 모듈이라 각자 테스트 컨텍스트에도 이 설정이 필요하며, common에 두면
 * course·notification·:app 어디서나 정확히 1개의 빈으로 존재해 통합 시 빈 이름 충돌이 없다.
 *
 * <h2>{@code @Scheduled} 전용 스레드 (전체 검토 B5)</h2>
 * {@code TaskScheduler} 빈이 하나뿐이면 {@code @EnableScheduling}은 그 빈을 쓰고, Boot의 기본 스케줄러는
 * 그 빈이 있어서 만들어지지 않는다. 그 하나가 notification의 SSE 하트비트 스케줄러라서 아웃박스 릴레이,
 * 특강 정원 복구, FCM 재시도가 하트비트와 스레드를 나눠 썼다. 그래서 {@code @Scheduled} 작업에는 여기서 만든
 * 전용 스케줄러를 붙인다.
 * <p>
 * 이 스케줄러는 빈이지만 타입 주입 후보에서 뺀다({@code autowireCandidate = false}). 후보가 둘이 되면 타입으로
 * {@code TaskScheduler}를 받는 곳이 어느 쪽인지 정하지 못한다. {@code SseConnectionService}는 필드의
 * {@code @Qualifier}에 기대는데, Lombok 생성자는 그 애너테이션을 생성자 인자로 옮기지 않는다(lombok.config 없음).
 * 빈으로 두는 이유는 종료 수명 주기다. 컨텍스트가 닫힐 때 새 작업은 받지 않고 실행 중인 작업(행 락을 쥔 FCM 재시도,
 * 아웃박스 릴레이)은 끝내게 둔 뒤 내려간다. 빈이 아니면 파괴 단계에서 바로 인터럽트된다.
 */
@EnableScheduling
@EnableResilientMethods
@Configuration
public class SchedulingRetryConfig implements SchedulingConfigurer {

    /**
     * {@code @Scheduled} 작업 수(아웃박스 릴레이, 특강 정원 복구, FCM 재시도)만큼 둔다. 한 작업이 늦어져도 다른 작업은
     * 제 주기에 돈다. 같은 작업은 fixedDelay라 스스로 겹치지 않는다. 작업을 더하면 이 값도 늘린다.
     */
    private static final int SCHEDULED_TASK_POOL_SIZE = 3;
    private static final String SCHEDULED_TASK_THREAD_NAME_PREFIX = "Scheduled-Task-";

    @Bean(autowireCandidate = false)
    public ThreadPoolTaskScheduler scheduledTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(SCHEDULED_TASK_POOL_SIZE);
        scheduler.setThreadNamePrefix(SCHEDULED_TASK_THREAD_NAME_PREFIX);
        return scheduler;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        // @Configuration 프록시를 거치므로 위 빈(싱글턴)을 돌려받는다
        taskRegistrar.setTaskScheduler(scheduledTaskScheduler());
    }
}
