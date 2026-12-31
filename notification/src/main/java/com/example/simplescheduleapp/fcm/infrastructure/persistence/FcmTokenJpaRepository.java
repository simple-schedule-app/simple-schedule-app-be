package com.example.simplescheduleapp.fcm.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

interface FcmTokenJpaRepository extends JpaRepository<FcmTokenEntity, Long> {

    Optional<FcmTokenEntity> findByFcmToken(String fcmToken);

    List<FcmTokenEntity> findAllByMemberId(Long memberId);

    /** 조회 없이 한 문장으로 지운다. 발송 콜백은 트랜잭션 밖에서 부르므로 여기서 연다. */
    @Transactional
    @Modifying
    @Query("DELETE FROM FcmTokenEntity t WHERE t.fcmToken = :fcmToken")
    void deleteByFcmToken(@Param("fcmToken") String fcmToken);
}
