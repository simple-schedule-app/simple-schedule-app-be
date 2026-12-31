package com.example.simplescheduleapp.fcm.infrastructure;

import com.example.simplescheduleapp.fcm.application.FcmSendRequest;
import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * FCM 전송 실패 로그에는 기기 토큰 원문이 남지 않는다.
 *
 * <p>FCM 토큰은 그 기기로 푸시를 보낼 수 있는 주소다. 로그는 토큰보다 넓게 퍼지고(수집기, 대시보드,
 * 공유 화면) 오래 남으므로 원문을 남기지 않는다. 같은 토큰의 반복 실패를 알아볼 수 있게 끝 몇 글자만 둔다.
 */
@DisplayName("FCM 전송 실패 로그 은(는)")
@ExtendWith(OutputCaptureExtension.class)
class FcmApiFutureCallbackLogTest {

    private static final String FCM_TOKEN = "fcm-device-token-SECRET-PART-0123456789-tail42";

    @DisplayName("토큰 원문 없이 끝 6글자만 남긴다")
    @Test
    void 토큰_원문을_남기지_않는다(CapturedOutput output) {
        FcmSendRequest request = new FcmSendRequest(1L, 7L, "제목", "본문");
        FcmApiFutureCallback callback = new FcmApiFutureCallback(request, FCM_TOKEN, mock(FcmFailureRecorder.class));

        callback.onFailure(new RuntimeException("UNREGISTERED"));

        // 양성 대조: 캡처가 실제로 로그를 보고 있다. 이것이 없으면 아래 부정 단언은 늘 통과한다.
        assertThat(output.getAll()).contains("FCM 비동기 전송 실패");
        assertThat(output.getAll()).doesNotContain(FCM_TOKEN);
        assertThat(output.getAll()).doesNotContain("SECRET-PART");
        assertThat(output.getAll()).contains("tail42");
    }
}
