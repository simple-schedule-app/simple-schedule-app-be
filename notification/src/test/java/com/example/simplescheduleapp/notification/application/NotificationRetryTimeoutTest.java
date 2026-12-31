package com.example.simplescheduleapp.notification.application;

import com.example.simplescheduleapp.fcm.application.FcmService;
import com.example.simplescheduleapp.notification.domain.FailedNotification;
import com.example.simplescheduleapp.notification.domain.FailedNotificationRepository;
import com.example.simplescheduleapp.notification.domain.NotificationType;
import com.google.api.core.SettableApiFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * FCM 재시도는 응답을 정해진 시간까지만 기다린다 (전체 검토 B5).
 *
 * <p>재시도는 실패 알림 행에 비관적 락을 걸고 새 트랜잭션 안에서 FCM 응답을 기다린다. 기다림에 끝이 없으면
 * 응답이 오지 않을 때 그 행 락과 DB 커넥션, 스케줄러 스레드를 계속 쥐고 있었다.
 * 시간이 지나면 전송을 취소하고 실패 한 번으로 센다.
 */
@DisplayName("FCM 재시도 은(는)")
class NotificationRetryTimeoutTest {

    private static final Long FAILED_NOTIFICATION_ID = 10L;

    private final FailedNotificationRepository failedNotificationRepository = mock(FailedNotificationRepository.class);
    private final FcmService fcmService = mock(FcmService.class);

    @DisplayName("FCM이 응답하지 않으면 시간 안에 끝나고, 전송을 취소하고, 재시도 횟수를 늘려 남긴다")
    @Test
    void 응답이_없으면_시간_안에_실패로_끝난다() {
        FailedNotification failed = new FailedNotification(1L, 2L, "제목", "본문", NotificationType.FCM, "이전 실패");
        int retryCountBefore = failed.getRetryCount();
        SettableApiFuture<String> neverCompletes = SettableApiFuture.create();
        given(failedNotificationRepository.findByIdWithLock(FAILED_NOTIFICATION_ID)).willReturn(Optional.of(failed));
        given(fcmService.retryFcmNotification(any())).willReturn(neverCompletes);
        NotificationRetryService service =
                new NotificationRetryService(failedNotificationRepository, fcmService, Duration.ofMillis(200));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> service.processSingleRetry(FAILED_NOTIFICATION_ID));

        assertThat(neverCompletes.isCancelled()).isTrue();
        assertThat(failed.getRetryCount()).isEqualTo(retryCountBefore + 1);
        verify(failedNotificationRepository).save(failed);
        verify(failedNotificationRepository, never()).delete(any());
    }

    @DisplayName("FCM이 시간 안에 응답하면 실패 알림을 지운다 (양성 대조)")
    @Test
    void 응답하면_지운다() {
        FailedNotification failed = new FailedNotification(1L, 2L, "제목", "본문", NotificationType.FCM, "이전 실패");
        SettableApiFuture<String> completed = SettableApiFuture.create();
        completed.set("message-id");
        given(failedNotificationRepository.findByIdWithLock(FAILED_NOTIFICATION_ID)).willReturn(Optional.of(failed));
        given(fcmService.retryFcmNotification(any())).willReturn(completed);
        NotificationRetryService service =
                new NotificationRetryService(failedNotificationRepository, fcmService, Duration.ofMillis(200));

        service.processSingleRetry(FAILED_NOTIFICATION_ID);

        verify(failedNotificationRepository).delete(failed);
        verify(failedNotificationRepository, never()).save(any());
    }
}
