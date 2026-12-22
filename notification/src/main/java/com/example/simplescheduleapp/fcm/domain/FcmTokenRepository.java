package com.example.simplescheduleapp.fcm.domain;


import java.util.List;
import java.util.Optional;

/**
 * {@code FcmToken} 영속 포트 — 순수 도메인 인터페이스 (ADR-0004).
 * <p>Spring Data/JPA 세부는 {@code infrastructure/persistence}의 어댑터에 격리된다.
 */
public interface FcmTokenRepository {

    /**
     * 새 토큰을 넣거나 기존 행을 고친다. 같은 토큰이 이미 있거나 고칠 행이 사라졌으면 {@link DuplicateFcmTokenException}을 던지고,
     * 그 시도는 반영되지 않는다. 호출자는 다시 읽어 소유자를 맞춘다.
     */
    FcmToken save(FcmToken fcmToken);

    /** 같은 기기 토큰의 행. 토큰은 UNIQUE라 많아야 하나다. */
    Optional<FcmToken> findByFcmToken(String fcmToken);

    /** 회원이 가진 모든 기기 토큰. 없으면 빈 목록이다. */
    List<FcmToken> findAllByMemberId(Long memberId);

    /** 등록이 풀린 토큰을 지운다. 이미 없으면 아무 일도 없다. */
    void deleteByFcmToken(String fcmToken);
}
