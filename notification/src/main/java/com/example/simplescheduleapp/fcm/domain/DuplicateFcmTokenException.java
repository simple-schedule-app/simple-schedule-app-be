package com.example.simplescheduleapp.fcm.domain;

/**
 * 같은 기기 토큰이 이미 등록돼 있다. 동시 등록에서 진 쪽이 받는다.
 * <p>등록 유스케이스가 잡아 다시 읽고 소유자를 맞춘다. HTTP로 나가는 오류가 아니다.
 */
public class DuplicateFcmTokenException extends RuntimeException {

    public DuplicateFcmTokenException(Throwable cause) {
        super("FCM 기기 토큰이 이미 등록돼 있다", cause);
    }
}
