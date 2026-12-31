package com.example.simplescheduleapp.fcm.application;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import com.example.simplescheduleapp.fcm.domain.DuplicateFcmTokenException;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.exception.FcmTokenExceptionCode;
import com.example.simplescheduleapp.fcm.infrastructure.FcmMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 기기 토큰 등록은 토큰 기준 upsert다(docs/plans/fcm-token-registration.md 4.1, 4.2, D1(a), D2(a)).
 * 토큰 하나는 회원 하나, 회원 하나는 토큰 여럿. 앱이 포그라운드마다 같은 토큰을 다시 보내므로 변화가 없으면 쓰지 않는다.
 */
@SuppressWarnings("NonAsciiCharacters")
@DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
@ExtendWith(MockitoExtension.class)
class FcmTokenRegistrationTest {

    private static final String TOKEN = "device-token";

    @Mock
    private FcmTokenRepository fcmTokenRepository;
    @Mock
    private FcmFailureRecorder fcmFailureRecorder;
    @Mock
    private FcmMessageSender fcmMessageSender;

    private FcmService fcmService;

    @BeforeEach
    void setUp() {
        fcmService = new FcmService(fcmTokenRepository, fcmFailureRecorder, fcmMessageSender);
    }

    @Test
    void 처음_보는_토큰은_그_회원의_것으로_넣는다() {
        given(fcmTokenRepository.findByFcmToken(TOKEN)).willReturn(Optional.empty());

        fcmService.addFcmToken(1L, TOKEN);

        ArgumentCaptor<FcmToken> saved = ArgumentCaptor.forClass(FcmToken.class);
        verify(fcmTokenRepository).save(saved.capture());
        assertThat(saved.getValue().getId()).isNull();
        assertThat(saved.getValue().getMemberId()).isEqualTo(1L);
        assertThat(saved.getValue().getFcmToken()).isEqualTo(TOKEN);
    }

    @Test
    void 같은_회원이_같은_토큰을_다시_보내면_쓰지_않는다() {
        given(fcmTokenRepository.findByFcmToken(TOKEN)).willReturn(Optional.of(FcmToken.reconstitute(10L, 1L, TOKEN)));

        fcmService.addFcmToken(1L, TOKEN);

        verify(fcmTokenRepository, never()).save(any());
    }

    @Test
    void 다른_회원이_같은_토큰을_보내면_그_행의_회원만_옮긴다() {
        given(fcmTokenRepository.findByFcmToken(TOKEN)).willReturn(Optional.of(FcmToken.reconstitute(10L, 1L, TOKEN)));

        fcmService.addFcmToken(2L, TOKEN);

        ArgumentCaptor<FcmToken> saved = ArgumentCaptor.forClass(FcmToken.class);
        verify(fcmTokenRepository).save(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(10L);
        assertThat(saved.getValue().getMemberId()).isEqualTo(2L);
        assertThat(saved.getValue().getFcmToken()).isEqualTo(TOKEN);
    }

    @Test
    void 동시_등록에_지면_다시_읽어_그_행의_회원을_옮긴다() {
        given(fcmTokenRepository.findByFcmToken(TOKEN))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(FcmToken.reconstitute(10L, 1L, TOKEN)));
        given(fcmTokenRepository.save(any()))
                .willThrow(new DuplicateFcmTokenException(new RuntimeException("uk_fcm_token_fcm_token")))
                .willAnswer(invocation -> invocation.getArgument(0));

        fcmService.addFcmToken(2L, TOKEN);

        ArgumentCaptor<FcmToken> saved = ArgumentCaptor.forClass(FcmToken.class);
        verify(fcmTokenRepository, times(2)).save(saved.capture());
        FcmToken reassigned = saved.getAllValues().get(1);
        assertThat(reassigned.getId()).isEqualTo(10L);
        assertThat(reassigned.getMemberId()).isEqualTo(2L);
    }

    @Test
    void 동시_등록에_졌는데_먼저_넣은_쪽이_같은_회원이면_더_쓰지_않는다() {
        given(fcmTokenRepository.findByFcmToken(TOKEN))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(FcmToken.reconstitute(10L, 2L, TOKEN)));
        given(fcmTokenRepository.save(any()))
                .willThrow(new DuplicateFcmTokenException(new RuntimeException("uk_fcm_token_fcm_token")));

        fcmService.addFcmToken(2L, TOKEN);

        verify(fcmTokenRepository, times(1)).save(any());
    }

    // 빈 토큰은 UNIQUE 하나를 모두가 나눠 가져 회원 사이를 오가고, 255자를 넘으면 열 길이 위반이 500으로 나간다(리뷰 QA m1).
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void 비었거나_공백뿐인_토큰은_400으로_거절하고_저장소에_닿지_않는다(String blank) {
        assertThatThrownBy(() -> fcmService.addFcmToken(1L, blank))
                .isInstanceOfSatisfying(ApplicationException.class,
                        e -> assertThat(e.getCode()).isEqualTo(FcmTokenExceptionCode.FCM_TOKEN_INVALID));

        verifyNoInteractions(fcmTokenRepository);
    }

    @Test
    void 열_길이_255자를_넘는_토큰은_거절한다() {
        assertThatThrownBy(() -> fcmService.addFcmToken(1L, "a".repeat(256)))
                .isInstanceOfSatisfying(ApplicationException.class,
                        e -> assertThat(e.getCode()).isEqualTo(FcmTokenExceptionCode.FCM_TOKEN_INVALID));

        verifyNoInteractions(fcmTokenRepository);
    }

    @Test
    void 길이가_딱_255자인_토큰은_받는다() {
        String longest = "a".repeat(255);
        given(fcmTokenRepository.findByFcmToken(longest)).willReturn(Optional.empty());

        fcmService.addFcmToken(1L, longest);

        verify(fcmTokenRepository).save(any());
    }
}
