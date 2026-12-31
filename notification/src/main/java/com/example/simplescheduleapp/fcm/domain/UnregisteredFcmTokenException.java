package com.example.simplescheduleapp.fcm.domain;

/**
 * 이 기기 토큰은 더 이상 등록돼 있지 않다(앱 삭제, 토큰 만료). 다시 보내도 성공하지 않는다.
 * <p>발송 유스케이스가 잡아 토큰을 지운다. 벤더 오류 코드는 전송 어댑터만 안다.
 */
public class UnregisteredFcmTokenException extends RuntimeException {

    public UnregisteredFcmTokenException(Throwable cause) {
        super("FCM 기기 토큰의 등록이 풀렸다", cause);
    }
}
