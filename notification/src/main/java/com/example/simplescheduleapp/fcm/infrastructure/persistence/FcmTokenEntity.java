package com.example.simplescheduleapp.fcm.infrastructure.persistence;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code FcmToken} 도메인의 JPA 영속 모델 (ADR-0004).
 */
// 운영 스키마는 V6가 만든다. 테스트(H2)는 엔티티로 스키마를 새로 만들므로 같은 제약을 여기에도 둔다.
// 로컬(MySQL, ddl-auto update)은 기존 열의 NULL 허용을 바꾸지 않고, 중복 행이 있으면 UNIQUE 추가가 조용히 실패한다
// (Hibernate 기본 DROP_RECREATE_QUIETLY). 로컬의 기존 fcm_token은 비우거나 지운 뒤 다시 띄운다.
@Table(name = "fcm_token",
        uniqueConstraints = @UniqueConstraint(name = "uk_fcm_token_fcm_token", columnNames = "fcm_token"),
        indexes = @Index(name = "idx_fcm_token_member_id", columnList = "member_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
@Entity
public class FcmTokenEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "fcm_id")
    private Long id;

    @Column(nullable = false)
    private Long memberId;

    @Column(nullable = false)
    private String fcmToken;

    public FcmTokenEntity(Long id, Long memberId, String fcmToken) {
        this.id = id;
        this.memberId = memberId;
        this.fcmToken = fcmToken;
    }
}
