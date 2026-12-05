package com.example.simplescheduleapp.sse.application.port.out;

/**
 * 이 인스턴스에서 SSE로 전달하지 못한 알림을 다른 경로로 보내는 출력 포트 (전체 검토 B10).
 *
 * <p>sse 코어가 소유하고 구현은 notification이 맡는다. 어떤 대체 경로(현재 FCM)를 쓸지는 알림 정책이라
 * sse가 알 필요가 없다. 그래서 이 포트로 새로 생기는 의존은 notification → sse뿐이다. sse → notification
 * ({@code NotificationRequest})은 이전부터 있던 부채다.
 *
 * <p>구현은 실패하면 예외를 던진다(예: FCM 토큰 없음). 받은 쪽은 그 예외를 삼키지 않고 위로 올려,
 * Redis 리스너 경계에서 한 번만 ERROR로 남게 한다.
 */
public interface SseDeliveryFallback {

    void deliver(Long senderId, Long targetId, String title, String body);
}
