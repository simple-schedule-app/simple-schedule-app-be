package com.example.simplescheduleapp.fcm.application;

import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.infrastructure.FcmMessageSender;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.api.core.SettableApiFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 발송은 회원의 모든 기기 토큰으로 간다. 토큰이 없으면 실패가 아니라 보낼 곳이 없는 것이다
 * (docs/plans/fcm-token-registration.md 4.3, F3~F7). 토큰별 실패 처리와 토큰별 재시도는 2단계다.
 */
@SuppressWarnings("NonAsciiCharacters")
@DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
@ExtendWith(MockitoExtension.class)
class FcmServiceMultiTokenTest {

    private static final long TARGET_ID = 2L;

    @Mock
    private FcmTokenRepository fcmTokenRepository;
    @Mock
    private FcmFailureRecorder fcmFailureRecorder;
    @Mock
    private FcmMessageSender fcmMessageSender;

    private FcmService fcmService;
    private final FcmSendRequest request = new FcmSendRequest(1L, TARGET_ID, "제목", "내용");

    @BeforeEach
    void setUp() {
        fcmService = new FcmService(fcmTokenRepository, fcmFailureRecorder, fcmMessageSender);
    }

    @Test
    void 기기가_둘이면_두_토큰으로_한_번씩_보낸다() {
        given(fcmTokenRepository.findAllByMemberId(TARGET_ID)).willReturn(List.of(
                FcmToken.reconstitute(1L, TARGET_ID, "phone"),
                FcmToken.reconstitute(2L, TARGET_ID, "tablet")));
        given(fcmMessageSender.sendFcmNotificationAsync(any(), any(), any()))
                .willReturn(ApiFutures.immediateFuture("message-id"));

        fcmService.sendFcmNotification(request);

        ArgumentCaptor<FcmToken> sent = ArgumentCaptor.forClass(FcmToken.class);
        verify(fcmMessageSender, times(2)).sendFcmNotificationAsync(sent.capture(), any(), any());
        assertThat(sent.getAllValues()).extracting(FcmToken::getFcmToken).containsExactlyInAnyOrder("phone", "tablet");
        verifyNoInteractions(fcmFailureRecorder);
    }

    @Test
    void 토큰이_없으면_보내지_않고_실패로_남기지도_않는다() {
        given(fcmTokenRepository.findAllByMemberId(TARGET_ID)).willReturn(List.of());

        assertThatCode(() -> fcmService.sendFcmNotification(request)).doesNotThrowAnyException();

        verifyNoInteractions(fcmMessageSender, fcmFailureRecorder);
    }

    @Test
    void 재시도_대상에게_토큰이_없으면_이미_끝난_결과를_돌려줘_실패_기록이_정리되게_한다() throws Exception {
        given(fcmTokenRepository.findAllByMemberId(TARGET_ID)).willReturn(List.of());

        ApiFuture<String> result = fcmService.retryFcmNotification(request);

        assertThat(result.isDone()).isTrue();
        assertThatCode(result::get).doesNotThrowAnyException();
        verifyNoInteractions(fcmMessageSender);
    }

    @Test
    void 재시도는_모든_기기로_보내고_모두_끝나야_끝난다() throws Exception {
        SettableApiFuture<String> phone = SettableApiFuture.create();
        SettableApiFuture<String> tablet = SettableApiFuture.create();
        givenTwoDevices(phone, tablet);

        ApiFuture<String> result = fcmService.retryFcmNotification(request);

        assertThat(result.isDone()).isFalse();
        phone.set("phone-message");
        assertThat(result.isDone()).isFalse();
        tablet.set("tablet-message");
        assertThat(result.isDone()).isTrue();
        assertThatCode(result::get).doesNotThrowAnyException();
    }

    @Test
    void 재시도에서_한_기기라도_실패하면_실패로_끝난다() {
        SettableApiFuture<String> phone = SettableApiFuture.create();
        SettableApiFuture<String> tablet = SettableApiFuture.create();
        givenTwoDevices(phone, tablet);

        ApiFuture<String> result = fcmService.retryFcmNotification(request);
        phone.set("phone-message");
        tablet.setException(new IllegalStateException("tablet unreachable"));

        assertThatThrownBy(result::get).isInstanceOf(ExecutionException.class);
    }

    private void givenTwoDevices(SettableApiFuture<String> phone, SettableApiFuture<String> tablet) {
        given(fcmTokenRepository.findAllByMemberId(TARGET_ID)).willReturn(List.of(
                FcmToken.reconstitute(1L, TARGET_ID, "phone"),
                FcmToken.reconstitute(2L, TARGET_ID, "tablet")));
        given(fcmMessageSender.sendFcmNotificationAsync(argThat(t -> t != null && "phone".equals(t.getFcmToken())), any(), any()))
                .willReturn(phone);
        given(fcmMessageSender.sendFcmNotificationAsync(argThat(t -> t != null && "tablet".equals(t.getFcmToken())), any(), any()))
                .willReturn(tablet);
    }
}
