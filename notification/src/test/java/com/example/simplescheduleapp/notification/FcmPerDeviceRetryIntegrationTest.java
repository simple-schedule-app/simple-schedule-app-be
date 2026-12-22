package com.example.simplescheduleapp.notification;

import com.example.simplescheduleapp.NotificationApplication;
import com.example.simplescheduleapp.fcm.application.FcmSendRequest;
import com.example.simplescheduleapp.fcm.application.FcmService;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.notification.application.NotificationRetryService;
import com.example.simplescheduleapp.notification.domain.FailedNotification;
import com.example.simplescheduleapp.notification.domain.FailedNotificationRepository;
import com.example.simplescheduleapp.notification.domain.NotificationType;
import com.example.simplescheduleapp.notification.infrastructure.NotificationRetryScheduler;
import com.example.simplescheduleapp.support.ApplicationTest;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.api.core.SettableApiFuture;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * 발송 실패부터 재시도까지 한 줄로 이어 본다: 콜백, 실패 기록 저장(엔티티, 매퍼), 재시도 서비스, 다시 발송.
 *
 * <p>각 부품의 단위 테스트는 토큰을 넘기기만 하면 통과하므로, 중간 어디서 토큰을 빠뜨려도(예: 매퍼) 재시도가 조용히
 * 모든 기기로 돌아간다. 그 이음매를 여기서 본다.
 */
@DisplayName("FCM 실패와 재시도는")
@SpringBootTest(classes = NotificationApplication.class)
class FcmPerDeviceRetryIntegrationTest extends ApplicationTest {

    private static final long MEMBER_ID = 990_101L;

    @Autowired
    private FcmService fcmService;
    @Autowired
    private NotificationRetryService notificationRetryService;
    @Autowired
    private FcmTokenRepository fcmTokenRepository;
    @Autowired
    private FailedNotificationRepository failedNotificationRepository;
    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private FirebaseMessaging firebaseMessaging;
    // 컨텍스트가 뜨자마자 도는 첫 재시도 주기가 이 테스트의 실패 행을 집지 않게 멈춘다
    @MockitoBean
    private NotificationRetryScheduler notificationRetryScheduler;

    private final List<String> sentTo = new CopyOnWriteArrayList<>();
    private final Map<String, ApiFuture<String>> results = new HashMap<>();

    @BeforeEach
    void setUp() {
        given(firebaseMessaging.sendAsync(any(Message.class))).willAnswer(invocation -> {
            String token = (String) ReflectionTestUtils.getField(invocation.getArgument(0, Message.class), "token");
            sentTo.add(token);
            return results.getOrDefault(token, ApiFutures.immediateFuture("message-" + token));
        });
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM fcm_token WHERE member_id = ?", MEMBER_ID);
        jdbc.update("DELETE FROM failed_notification WHERE target_id = ?", MEMBER_ID);
    }

    @DisplayName("실패한 기기에만 다시 보내고, 등록이 풀린 토큰은 지운다")
    @Test
    void retriesOnlyTheFailedDevice() {
        // given: 기기 셋. 하나는 받고, 하나는 일시 오류, 하나는 앱이 지워졌다
        List.of("it-phone", "it-tablet", "it-uninstalled")
                .forEach(token -> fcmTokenRepository.save(new FcmToken(MEMBER_ID, token)));
        FirebaseMessagingException unregistered = mock(FirebaseMessagingException.class);
        given(unregistered.getMessagingErrorCode()).willReturn(MessagingErrorCode.UNREGISTERED);
        results.put("it-tablet", ApiFutures.immediateFailedFuture(new IllegalStateException("temporarily unavailable")));
        results.put("it-uninstalled", ApiFutures.immediateFailedFuture(unregistered));

        // when: 발송
        fcmService.sendFcmNotification(new FcmSendRequest(1L, MEMBER_ID, "제목", "내용"));

        // then: 실패 기록은 태블릿 하나, 지워진 앱의 토큰만 사라졌다
        assertThat(sentTo).containsExactlyInAnyOrder("it-phone", "it-tablet", "it-uninstalled");
        List<FailedNotification> failures = failures();
        assertThat(failures).extracting(FailedNotification::getFcmToken).containsExactly("it-tablet");
        assertThat(fcmTokenRepository.findAllByMemberId(MEMBER_ID)).extracting(FcmToken::getFcmToken)
                .containsExactlyInAnyOrder("it-phone", "it-tablet");

        // when: 또 실패하는 재시도. 저장을 한 번 더 거쳐도 기기 정보가 남아야 한다
        sentTo.clear();
        notificationRetryService.processSingleRetry(failures.getFirst().getId());

        assertThat(sentTo).containsExactly("it-tablet");
        assertThat(failures()).singleElement().satisfies(failure -> {
            assertThat(failure.getFcmToken()).isEqualTo("it-tablet");
            assertThat(failure.getRetryCount()).isEqualTo(2);
        });

        // when: 이번에는 성공하는 재시도
        sentTo.clear();
        results.remove("it-tablet");
        notificationRetryService.processSingleRetry(failures.getFirst().getId());

        assertThat(sentTo).containsExactly("it-tablet");
        assertThat(failures()).isEmpty();
        // 끝난 기록은 행만 남고(소프트 삭제) 토큰은 비운다
        assertThat(jdbc.queryForList("SELECT fcm_token FROM failed_notification WHERE target_id = ?", String.class, MEMBER_ID))
                .containsExactly((String) null);
    }

    @DisplayName("재시도가 기다리는 동안 Firebase 스레드에서 등록이 풀렸다고 오면 토큰과 실패 기록을 함께 정리한다")
    @Test
    void cleansUpWhenUnregisteredArrivesOnAnotherThread() throws Exception {
        fcmTokenRepository.save(new FcmToken(MEMBER_ID, "it-tablet"));
        FailedNotification failure = failedNotificationRepository.save(new FailedNotification(
                1L, MEMBER_ID, "제목", "내용", NotificationType.FCM, "이전 실패").forDevice("it-tablet"));
        FirebaseMessagingException unregistered = mock(FirebaseMessagingException.class);
        given(unregistered.getMessagingErrorCode()).willReturn(MessagingErrorCode.UNREGISTERED);
        SettableApiFuture<String> pending = SettableApiFuture.create();
        results.put("it-tablet", pending);

        // 운영처럼 재시도 스레드가 실패 행의 락을 쥐고 기다리는 동안, 삭제는 응답을 받은 다른 스레드에서 돈다
        Thread firebase = new Thread(() -> {
            await().until(() -> sentTo.contains("it-tablet"));
            pending.setException(unregistered);
        });
        firebase.start();
        notificationRetryService.processSingleRetry(failure.getId());
        firebase.join();

        assertThat(fcmTokenRepository.findByFcmToken("it-tablet")).isEmpty();
        assertThat(failures()).isEmpty();
    }

    @DisplayName("기기를 남기기 전의 실패 기록은 전처럼 회원의 모든 기기로 다시 보낸다")
    @Test
    void retriesAllDevicesForARecordWithoutDevice() {
        List.of("it-phone", "it-tablet").forEach(token -> fcmTokenRepository.save(new FcmToken(MEMBER_ID, token)));
        FailedNotification old = failedNotificationRepository.save(new FailedNotification(
                1L, MEMBER_ID, "제목", "내용",
                NotificationType.FCM, "이전 실패"));

        notificationRetryService.processSingleRetry(old.getId());

        assertThat(sentTo).containsExactlyInAnyOrder("it-phone", "it-tablet");
        assertThat(failures()).isEmpty();
    }

    private List<FailedNotification> failures() {
        return failedNotificationRepository.findAll().stream()
                .filter(failure -> failure.getTargetId().equals(MEMBER_ID)).toList();
    }
}
