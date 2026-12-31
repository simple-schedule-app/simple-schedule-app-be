package com.example.simplescheduleapp.notification.infrastructure.persistence;

import com.example.simplescheduleapp.common.persistence.SoftDeletedDomain;
import com.example.simplescheduleapp.notification.domain.NotificationType;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import static com.example.simplescheduleapp.common.SqlRestrictionClause.DELETED_DATE_IS_NULL;

/**
 * {@code FailedNotification} 도메인의 JPA 영속 모델 (ADR-0004).
 * <p>테이블·컬럼·소프트삭제 SQL·감사 타임스탬프 등 저장 관심사만 담당하고,
 * 도메인 불변식/행위는 순수 {@code FailedNotification}이 보유한다. 변환은 매퍼가 한다.
 */
@SQLRestriction(DELETED_DATE_IS_NULL)
// 끝난 기록에는 기기 토큰을 남기지 않는다. 토큰은 푸시를 보낼 수 있는 주소이고, 재시도가 끝나면 쓸 일이 없다.
@SQLDelete(sql = "UPDATE failed_notification SET deleted_date = CURRENT_TIMESTAMP, fcm_token = NULL WHERE id = ?")
@Table(name = "failed_notification")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
@Entity
public class FailedNotificationEntity extends SoftDeletedDomain {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String uuid;
    private Long senderId;
    private Long targetId;
    private String title;
    private String body;

    @Enumerated(EnumType.STRING)
    private NotificationType type;

    private String failReason;
    private int retryCount;

    /** 실패한 기기. 토큰을 남기기 전(V6 이전)의 행은 NULL이고, 그 재시도는 모든 기기로 간다. */
    private String fcmToken;

    public FailedNotificationEntity(
            Long id,
            String uuid,
            Long senderId,
            Long targetId,
            String title,
            String body,
            NotificationType type,
            String failReason,
            int retryCount,
            String fcmToken
    ) {
        this.id = id;
        this.uuid = uuid;
        this.senderId = senderId;
        this.targetId = targetId;
        this.title = title;
        this.body = body;
        this.type = type;
        this.failReason = failReason;
        this.retryCount = retryCount;
        this.fcmToken = fcmToken;
    }
}
