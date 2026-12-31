package com.example.simplescheduleapp.fcm.domain;

/**
 * 읽고 저장하는 사이 같은 기기 토큰의 행이 바뀌었다. 다른 등록이 먼저 넣었거나, 발송 쪽이 등록이 풀린 토큰으로 보고 지웠다.
 * <p>등록 유스케이스가 잡아 다시 읽고 소유자를 맞춘다. HTTP로 나가는 오류가 아니다.
 */
public class DuplicateFcmTokenException extends RuntimeException {

    public DuplicateFcmTokenException(Throwable cause) {
        super("FCM 기기 토큰의 행이 저장하는 사이 바뀌었다", cause);
    }
}
