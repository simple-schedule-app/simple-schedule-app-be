package com.example.simplescheduleapp.fcm.domain;

import lombok.Getter;

import java.util.Objects;

/**
 * FCM 디바이스 토큰 — 순수 도메인 모델 (ADR-0004).
 * <p>JPA/프레임워크 의존 0. 영속 매핑은 {@code infrastructure/persistence}의
 * {@code FcmTokenEntity}가 담당한다.
 */
@Getter
public class FcmToken {

    private final Long id;
    private final Long memberId;
    private final String fcmToken;

    public FcmToken(Long memberId, String fcmToken) {
        this(null, memberId, fcmToken);
    }

    private FcmToken(Long id, Long memberId, String fcmToken) {
        this.id = id;
        this.memberId = memberId;
        this.fcmToken = fcmToken;
    }

    /** 이 기기 토큰이 그 회원의 것인지. */
    public boolean isOwnedBy(Long memberId) {
        return Objects.equals(this.memberId, memberId);
    }

    /**
     * 같은 기기 토큰을 다른 회원에게 옮긴다. 한 기기에서 계정을 바꾼 경우다.
     * 토큰 하나는 회원 하나만 갖는다(UNIQUE, docs/plans/fcm-token-registration.md 4.1).
     */
    public FcmToken reassignTo(Long memberId) {
        return new FcmToken(id, memberId, fcmToken);
    }

    /** DB 복원용 재구성 팩토리 — 매퍼 전용. */
    public static FcmToken reconstitute(Long id, Long memberId, String fcmToken) {
        return new FcmToken(id, memberId, fcmToken);
    }
}
