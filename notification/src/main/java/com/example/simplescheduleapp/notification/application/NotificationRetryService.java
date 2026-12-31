package com.example.simplescheduleapp.notification.application;

import com.example.simplescheduleapp.fcm.application.FcmService;
import com.example.simplescheduleapp.notification.application.event.NotificationRequest;
import com.example.simplescheduleapp.notification.domain.FailedNotificationRepository;
import com.google.api.core.ApiFuture;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
@Component
public class NotificationRetryService {

    /**
     * FCM 응답을 기다리는 상한(전체 검토 B5). 재시도는 실패 알림 행에 비관적 락을 걸고 새 트랜잭션 안에서 기다리므로,
     * 끝없이 기다리면 그 행 락과 DB 커넥션, 스케줄러 스레드를 계속 쥔다. FcmConfig의 HTTP 타임아웃 합(연결 5초 + 쓰기 5초
     * + 읽기 10초 = 20초)보다 길게 둬서, 보통은 HTTP 계층이 먼저 실패를 내고 이 상한은 그 밖의 대기를 막는다.
     * 하나를 바꾸면 다른 쪽도 맞춘다.
     */
    static final Duration SEND_TIMEOUT = Duration.ofSeconds(25);

    private final FailedNotificationRepository failedNotificationRepository;
    private final FcmService fcmService;
    private final Duration sendTimeout;

    @Autowired
    public NotificationRetryService(FailedNotificationRepository failedNotificationRepository, FcmService fcmService) {
        this(failedNotificationRepository, fcmService, SEND_TIMEOUT);
    }

    NotificationRetryService(FailedNotificationRepository failedNotificationRepository, FcmService fcmService,
                             Duration sendTimeout) {
        this.failedNotificationRepository = failedNotificationRepository;
        this.fcmService = fcmService;
        this.sendTimeout = sendTimeout;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void processSingleRetry(Long id) {
        failedNotificationRepository.findByIdWithLock(id).ifPresent(failedNotification -> {
            ApiFuture<String> sending = null;
            try {
                NotificationRequest request = NotificationRequest.fromFail(failedNotification);
                sending = fcmService.retryFcmNotification(
                        request.toFcmSendRequest().toDevice(failedNotification.getFcmToken()));
                sending.get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);

                // 성공 시 삭제
                failedNotificationRepository.delete(failedNotification);
            } catch (TimeoutException e) {
                // 취소해도 FCM이 이미 받았을 수 있다. 그러면 다음 재시도가 같은 알림을 한 번 더 보낸다(최소 한 번 전달).
                sending.cancel(true);
                log.warn("알림 재전송 응답 대기 시간 초과로 전송을 취소한다. ID: {}, 대기 상한: {}ms",
                        failedNotification.getId(), sendTimeout.toMillis());
                failedNotification.incrementRetryCount();
                failedNotificationRepository.save(failedNotification);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("알림 재전송 중 인터럽트 발생. ID: {}, Reason: {}", failedNotification.getId(), e.getMessage());
                failedNotification.incrementRetryCount();
                failedNotificationRepository.save(failedNotification);
            } catch (Exception e) {
                log.warn("알림 재전송 실패. ID: {}, Reason: {}", failedNotification.getId(), e.getMessage());
                failedNotification.incrementRetryCount();
                failedNotificationRepository.save(failedNotification);
            }
        });
    }
}
