package com.example.simplescheduleapp.fcm.infrastructure;

import com.example.simplescheduleapp.fcm.application.FcmSendRequest;
import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import com.google.api.core.ApiFutureCallback;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Firebase 비동기 전송 콜백 어댑터.
 *
 * <p>실패 시 {@link FcmFailureRecorder} 포트로 보고만 한다 — 이전에는 여기서
 * {@code notification.domain}의 {@code FailedNotification}을 직접 만들어 저장해
 * fcm → notification 역방향 의존(슬라이스 순환)을 만들었다. (ADR-0004)
 */
@Slf4j
@RequiredArgsConstructor
public class FcmApiFutureCallback implements ApiFutureCallback<String> {

    private static final int VISIBLE_TOKEN_SUFFIX = 6;

    private final FcmSendRequest event;
    private final String fcmToken;
    private final FcmFailureRecorder fcmFailureRecorder;

    @Override
    public void onFailure(Throwable t) {
        log.error("FCM 비동기 전송 실패 - target member Id: {}, token: {}, exception: {}",
                event.targetId(), maskToken(fcmToken), t.getMessage());

        fcmFailureRecorder.recordFailure(event, fcmToken, t.getMessage());
        log.info("FCM 전송 실패를 보고했습니다. targetId: {}", event.targetId());
    }

    /**
     * 기기 토큰은 그 기기로 푸시를 보낼 수 있는 주소라 원문을 로그에 남기지 않는다.
     * 같은 토큰의 반복 실패를 알아볼 수 있게 끝 {@value #VISIBLE_TOKEN_SUFFIX}글자만 둔다.
     */
    private static String maskToken(String token) {
        if (token == null || token.length() <= VISIBLE_TOKEN_SUFFIX) {
            return "***";
        }
        return "***" + token.substring(token.length() - VISIBLE_TOKEN_SUFFIX);
    }

    @Override
    public void onSuccess(String result) {
        if (result == null) {
            return; // 보내지 않고 끝났다: 등록이 풀린 토큰이라 FcmService가 지우고 로그를 남겼다
        }
        log.info("FCM 비동기 전송 성공 - result: {}, target member ID: {}",
                result, event.targetId());
    }
}
