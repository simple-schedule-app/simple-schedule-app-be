package com.example.simplescheduleapp.fcm.application;

import com.example.simplescheduleapp.NotificationApplication;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.exception.FcmTokenExceptionCode;
import com.example.simplescheduleapp.notification.domain.FailedNotification;
import com.example.simplescheduleapp.notification.domain.FailedNotificationRepository;
import com.example.simplescheduleapp.support.ApplicationTest;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutureCallback;
import com.google.api.core.ApiFutures;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@DisplayName("FcmService 실패 테스트")
@SuppressWarnings("NonAsciiCharacters")
@DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
@SpringBootTest(classes = NotificationApplication.class)
public class FcmServiceFailureTest extends ApplicationTest {

    @Autowired
    private FcmService fcmService;

    @MockitoBean
    private FcmTokenRepository fcmTokenRepository;

    @MockitoBean
    private FailedNotificationRepository failedNotificationRepository;

    @MockitoBean
    private FirebaseMessaging firebaseMessaging;

    private Long tutorId = 1L;
    private Long studentId = 2L;
    private FcmToken fcmToken;
    // fcm이 소유한 입력 계약. 실패 기록은 실제 FcmFailureRecorderAdapter(포트 구현)를 거쳐
    // FailedNotificationRepository에 저장되므로 아래 단정은 그대로 유효하다. (ADR-0004)
    private FcmSendRequest event;

    @BeforeEach
    void setUp() {
        fcmToken = new FcmToken(studentId, "test-token");
        event = new FcmSendRequest(tutorId, studentId, "제목", "내용");

        given(fcmTokenRepository.findAllByMemberId(studentId)).willReturn(List.of(fcmToken));
    }

    @Test
    void FCM_비동기_전송에_실패하면_실패_알림을_DB에_저장한다() {
        // given
        FcmToken fcmToken = new FcmToken(studentId, "test-token");
        given(fcmTokenRepository.findAllByMemberId(studentId)).willReturn(List.of(fcmToken));

        ArgumentCaptor<ApiFutureCallback<String>> callbackCaptor = ArgumentCaptor.forClass(ApiFutureCallback.class);

        try (MockedStatic<FirebaseMessaging> fbMock = mockStatic(FirebaseMessaging.class);
             MockedStatic<ApiFutures> afMock = mockStatic(ApiFutures.class)) {

            fbMock.when(FirebaseMessaging::getInstance).thenReturn(firebaseMessaging);
            when(firebaseMessaging.sendAsync(any(Message.class))).thenReturn(mock(ApiFuture.class));
            afMock.when(() -> ApiFutures.addCallback(any(), callbackCaptor.capture(), any())).then(invocation -> null);

            // when
            fcmService.sendFcmNotification(event);
            callbackCaptor.getValue().onFailure(new RuntimeException("FCM 실패 성공 !")); // 실패 콜백 수동 실행

            // then
            ArgumentCaptor<FailedNotification> captor = ArgumentCaptor.forClass(FailedNotification.class);
            verify(failedNotificationRepository).save(captor.capture());
            assertThat(captor.getValue().getTargetId()).isEqualTo(studentId);
            assertThat(captor.getValue().getFailReason()).isEqualTo("FCM 실패 성공 !");
        }
    }

    // 스펙 변경(docs/plans/fcm-token-registration.md 4.3, 2026-12-06 승인): 토큰이 없으면 보낼 곳이 없는 것이지
    // 실패가 아니다. 실패로 남기면 재시도 스케줄러가 토큰이 생길 때까지 의미 없는 시도를 반복한다(F6).
    @Test
    void FCM_토큰이_없으면_보내지_않고_실패로_저장하지_않는다() {
        // given
        given(fcmTokenRepository.findAllByMemberId(2L)).willReturn(List.of());

        // when
        fcmService.sendFcmNotification(event);

        // then
        verify(firebaseMessaging, never()).sendAsync(any(Message.class));
        verify(failedNotificationRepository, never()).save(any());
    }

    @Test
    void FCM_토큰이_없으면_보내지_않고_실패로_저장하지_않는다_호출_0회() {
        // given
        FcmSendRequest event = new FcmSendRequest(tutorId, studentId, "제목", "내용");
        given(fcmTokenRepository.findAllByMemberId(studentId)).willReturn(List.of()); // 토큰이 없는 상황

        // when
        fcmService.sendFcmNotification(event);

        // then
        // FCM 전송(sendAsync) 자체가 호출되지 않았는지 검증
        verify(firebaseMessaging, never()).sendAsync(any(Message.class));

        // 실패 알림을 남기지 않는지 검증
        verify(failedNotificationRepository, times(0)).save(any());
    }
}
