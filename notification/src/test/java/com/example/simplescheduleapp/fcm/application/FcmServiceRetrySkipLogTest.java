package com.example.simplescheduleapp.fcm.application;

import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.infrastructure.FcmMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 재시도를 보내지 않고 끝낸 이유가 로그에서 갈린다.
 *
 * <p>둘 다 실패 기록은 성공한 때와 똑같이 정리되므로, 버린 알림이 몇 건인지는 로그로만 셀 수 있다.
 */
@DisplayName("FcmService 가 재시도를 보내지 않고 끝낼 때")
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class FcmServiceRetrySkipLogTest {

    private static final long MEMBER_ID = 2L;
    private static final long OTHER_MEMBER_ID = 9L;
    private static final String NO_TOKEN = "재시도 대상에게 FCM 토큰이 없어";
    private static final String DEVICE_GONE = "실패한 기기의 토큰이 지워졌거나 다른 회원의 것이 되어";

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

    @DisplayName("기기의 주인이 바뀌었으면 토큰이 없다고 적지 않는다")
    @Test
    void ownerChanged(CapturedOutput output) throws Exception {
        given(fcmTokenRepository.findByFcmToken("tablet-token"))
                .willReturn(Optional.of(FcmToken.reconstitute(2L, OTHER_MEMBER_ID, "tablet-token")));

        assertThat(fcmService.retryFcmNotification(request.toDevice("tablet-token")).get()).isNull();

        assertThat(output).contains(DEVICE_GONE).contains("targetId: 2").doesNotContain(NO_TOKEN);
        assertThat(output).as("기기 토큰은 로그에 남기지 않는다").doesNotContain("tablet-token");
        verifyNoInteractions(fcmMessageSender);
    }

    @DisplayName("기기의 토큰이 지워졌으면 토큰이 없다고 적지 않는다")
    @Test
    void tokenDeleted(CapturedOutput output) throws Exception {
        given(fcmTokenRepository.findByFcmToken("tablet-token")).willReturn(Optional.empty());

        assertThat(fcmService.retryFcmNotification(request.toDevice("tablet-token")).get()).isNull();

        assertThat(output).contains(DEVICE_GONE).doesNotContain(NO_TOKEN).doesNotContain("tablet-token");
    }

    @DisplayName("기기를 남기기 전의 기록이고 회원에게 토큰이 없으면 토큰이 없다고 적는다 (대조)")
    @Test
    void memberHasNoToken(CapturedOutput output) throws Exception {
        given(fcmTokenRepository.findAllByMemberId(MEMBER_ID)).willReturn(List.of());

        assertThat(fcmService.retryFcmNotification(request).get()).isNull();

        assertThat(output).contains(NO_TOKEN).contains("targetId: 2").doesNotContain(DEVICE_GONE);
    }
}
