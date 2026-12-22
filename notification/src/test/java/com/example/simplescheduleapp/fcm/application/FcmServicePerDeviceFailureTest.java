package com.example.simplescheduleapp.fcm.application;

import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.domain.UnregisteredFcmTokenException;
import com.example.simplescheduleapp.fcm.infrastructure.FcmMessageSender;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.api.core.SettableApiFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * 기기마다 결과를 따로 다룬다 (docs/plans/fcm-token-registration.md 2단계, D3(a)).
 *
 * <p>1단계에서는 실패 기록에 기기가 없어 재시도가 모든 기기로 다시 갔다. 기기 N대가 모두 실패하면 한 바퀴에 N×N건이 나가고,
 * 이미 받은 기기도 같은 알림을 또 받았다.
 */
@DisplayName("FcmService 의 기기별 처리는")
@ExtendWith(MockitoExtension.class)
class FcmServicePerDeviceFailureTest {

    private static final long MEMBER_ID = 2L;
    private static final long OTHER_MEMBER_ID = 9L;

    @Mock
    private FcmTokenRepository fcmTokenRepository;
    @Mock
    private FcmFailureRecorder fcmFailureRecorder;
    @Mock
    private FcmMessageSender fcmMessageSender;

    private FcmService fcmService;
    private final FcmSendRequest request = new FcmSendRequest(1L, MEMBER_ID, "제목", "내용");

    @BeforeEach
    void setUp() {
        fcmService = new FcmService(fcmTokenRepository, fcmFailureRecorder, fcmMessageSender);
    }

    @DisplayName("한 기기만 실패하면 그 기기 토큰으로 실패를 한 번 남긴다")
    @Test
    void recordsOnlyTheFailedDevice() {
        givenDevices("phone", "tablet");
        givenResult("phone", ApiFutures.immediateFuture("message-id"));
        givenResult("tablet", ApiFutures.immediateFailedFuture(new IllegalStateException("tablet unreachable")));

        fcmService.sendFcmNotification(request);

        verify(fcmFailureRecorder).recordFailure(request, "tablet", "tablet unreachable");
        verifyNoMoreInteractions(fcmFailureRecorder);
        verify(fcmTokenRepository, never()).deleteByFcmToken(any());
    }

    @DisplayName("등록이 풀린 토큰은 지우고 실패로 남기지 않으며, 다른 기기의 토큰은 그대로 둔다")
    @Test
    void deletesUnregisteredTokenWithoutRecording() {
        givenDevices("phone", "uninstalled");
        givenResult("phone", ApiFutures.immediateFuture("message-id"));
        givenResult("uninstalled", ApiFutures.immediateFailedFuture(unregistered()));

        fcmService.sendFcmNotification(request);

        verify(fcmTokenRepository).deleteByFcmToken("uninstalled");
        verify(fcmTokenRepository, never()).deleteByFcmToken("phone");
        verifyNoInteractions(fcmFailureRecorder);
    }

    @DisplayName("등록이 풀린 토큰을 지우다 실패하면 실패로 남겨 재시도가 다시 지우게 한다")
    @Test
    void recordsWhenDeletionFails() {
        givenDevices("uninstalled");
        givenResult("uninstalled", ApiFutures.immediateFailedFuture(unregistered()));
        willThrow(new IllegalStateException("db down")).given(fcmTokenRepository).deleteByFcmToken("uninstalled");

        fcmService.sendFcmNotification(request);

        verify(fcmFailureRecorder).recordFailure(request, "uninstalled", "db down");
    }

    @DisplayName("재시도는 기록된 기기에만 보내고 회원의 다른 기기는 조회하지도 않는다")
    @Test
    void retriesOnlyTheRecordedDevice() throws Exception {
        given(fcmTokenRepository.findByFcmToken("tablet"))
                .willReturn(Optional.of(FcmToken.reconstitute(2L, MEMBER_ID, "tablet")));
        givenResult("tablet", ApiFutures.immediateFuture("tablet-message"));

        ApiFuture<String> result = fcmService.retryFcmNotification(request.toDevice("tablet"));

        assertThat(result.get()).isEqualTo("tablet-message");
        verify(fcmMessageSender, times(1)).sendFcmNotificationAsync(any(), any(), any());
        verify(fcmTokenRepository, never()).findAllByMemberId(any());
    }

    @DisplayName("재시도 전에 다른 회원이 그 기기에서 로그인했으면 보내지 않고 끝낸다")
    @Test
    void doesNotRetryToADeviceThatMovedToAnotherMember() throws Exception {
        given(fcmTokenRepository.findByFcmToken("tablet"))
                .willReturn(Optional.of(FcmToken.reconstitute(2L, OTHER_MEMBER_ID, "tablet")));

        ApiFuture<String> result = fcmService.retryFcmNotification(request.toDevice("tablet"));

        assertThat(result.isDone()).isTrue();
        assertThat(result.get()).isNull();
        verifyNoInteractions(fcmMessageSender);
    }

    @DisplayName("재시도에서 등록이 풀린 것을 알면 토큰을 지우고 끝난 것으로 돌려줘 실패 기록이 정리되게 한다")
    @Test
    void retryDeletesUnregisteredTokenAndCompletes() throws Exception {
        given(fcmTokenRepository.findByFcmToken("uninstalled"))
                .willReturn(Optional.of(FcmToken.reconstitute(2L, MEMBER_ID, "uninstalled")));
        givenResult("uninstalled", ApiFutures.immediateFailedFuture(unregistered()));

        ApiFuture<String> result = fcmService.retryFcmNotification(request.toDevice("uninstalled"));

        assertThat(result.get()).isEmpty();
        verify(fcmTokenRepository).deleteByFcmToken("uninstalled");
    }

    @DisplayName("재시도가 다른 이유로 또 실패하면 실패로 끝나 재시도 횟수가 오르게 한다 (대조)")
    @Test
    void retryFailsForOtherErrors() {
        given(fcmTokenRepository.findByFcmToken("tablet"))
                .willReturn(Optional.of(FcmToken.reconstitute(2L, MEMBER_ID, "tablet")));
        givenResult("tablet", ApiFutures.immediateFailedFuture(new IllegalStateException("still unreachable")));

        ApiFuture<String> result = fcmService.retryFcmNotification(request.toDevice("tablet"));

        assertThatThrownBy(result::get).isInstanceOf(ExecutionException.class).hasMessageContaining("still unreachable");
        verify(fcmTokenRepository, never()).deleteByFcmToken(any());
    }

    @DisplayName("재시도를 취소하면 기다리던 전송까지 취소된다 (응답이 없을 때 재시도 서비스가 끊는 길)")
    @Test
    void cancellationReachesTheSend() {
        SettableApiFuture<String> pending = SettableApiFuture.create();
        given(fcmTokenRepository.findByFcmToken("tablet"))
                .willReturn(Optional.of(FcmToken.reconstitute(2L, MEMBER_ID, "tablet")));
        givenResult("tablet", pending);

        fcmService.retryFcmNotification(request.toDevice("tablet")).cancel(true);

        assertThat(pending.isCancelled()).isTrue();
    }

    @DisplayName("요청을 문자열로 바꿔도 기기 토큰이 나오지 않는다")
    @Test
    void requestStringHidesTheToken() {
        assertThat(request.toDevice("SECRET-TOKEN").toString())
                .contains("targetId=" + MEMBER_ID)
                .doesNotContain("SECRET-TOKEN");
    }

    private static UnregisteredFcmTokenException unregistered() {
        return new UnregisteredFcmTokenException(new IllegalStateException("UNREGISTERED"));
    }

    private void givenDevices(String... tokens) {
        given(fcmTokenRepository.findAllByMemberId(MEMBER_ID)).willReturn(
                List.of(tokens).stream().map(token -> FcmToken.reconstitute(1L, MEMBER_ID, token)).toList());
    }

    private void givenResult(String token, ApiFuture<String> result) {
        given(fcmMessageSender.sendFcmNotificationAsync(argThat(t -> t != null && token.equals(t.getFcmToken())), any(), any()))
                .willReturn(result);
    }
}
