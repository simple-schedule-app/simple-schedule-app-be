package com.example.simplescheduleapp.fcm.application;

/**
 * FCM 전송 요청 — fcm 슬라이스가 <b>스스로 소유하는</b> 입력 계약 (ADR-0004, 구조 리뷰).
 *
 * <p>이전에는 {@code notification.application.event.NotificationRequest}를 그대로 받아
 * fcm → notification 방향 의존을 만들었다(notification → fcm 과 합쳐져 슬라이스 순환).
 * 자기 계약을 소유하면 호출자(notification)가 이 타입으로 변환해 넘기므로 의존은 한 방향만 남는다.
 *
 * @param fcmToken 이 기기에만 보낸다(실패한 기기로의 재시도). null이면 회원의 모든 기기로 보낸다.
 */
public record FcmSendRequest(
        Long senderId,
        Long targetId,
        String title,
        String body,
        String fcmToken
) {

    /** 회원의 모든 기기로 보내는 요청. */
    public FcmSendRequest(Long senderId, Long targetId, String title, String body) {
        this(senderId, targetId, title, body, null);
    }

    /** 같은 알림을 그 기기에만 보내는 요청. null이면 모든 기기다. */
    public FcmSendRequest toDevice(String fcmToken) {
        return new FcmSendRequest(senderId, targetId, title, body, fcmToken);
    }

    /** 기기 토큰은 푸시를 보낼 수 있는 주소라, record 기본 문구로 로그에 찍히지 않게 뺀다. */
    @Override
    public String toString() {
        return "FcmSendRequest[senderId=" + senderId + ", targetId=" + targetId + ", title=" + title
                + ", body=" + body + ", oneDevice=" + (fcmToken != null) + "]";
    }
}
