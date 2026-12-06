package com.example.simplescheduleapp.fcm.domain;


import java.util.List;
import java.util.Optional;

/**
 * {@code FcmToken} 영속 포트 — 순수 도메인 인터페이스 (ADR-0004).
 * <p>Spring Data/JPA 세부는 {@code infrastructure/persistence}의 어댑터에 격리된다.
 */
public interface FcmTokenRepository {

    /**
     * 새 토큰을 넣거나 기존 행을 고친다. 같은 토큰을 다른 요청이 먼저 넣었으면(동시 등록에 진 경우)
     * {@link DuplicateFcmTokenException}을 던진다. 실패한 시도는 그 시도의 트랜잭션과 함께 끝나므로
     * 호출자는 바깥 트랜잭션 없이 다시 읽어 소유자를 맞춘다(PostgreSQL은 제약 위반 뒤 트랜잭션 전체를 abort한다).
     */
    FcmToken save(FcmToken fcmToken);

    /** 같은 기기 토큰의 행. 토큰은 UNIQUE라 많아야 하나다. */
    Optional<FcmToken> findByFcmToken(String fcmToken);

    /** 회원이 가진 모든 기기 토큰. 없으면 빈 목록이다. */
    List<FcmToken> findAllByMemberId(Long memberId);
}
