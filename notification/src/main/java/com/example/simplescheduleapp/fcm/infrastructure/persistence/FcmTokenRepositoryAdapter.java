package com.example.simplescheduleapp.fcm.infrastructure.persistence;

import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import lombok.RequiredArgsConstructor;
import com.example.simplescheduleapp.fcm.domain.DuplicateFcmTokenException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * {@code FcmTokenRepository} 포트의 JPA 어댑터 (ADR-0004).
 */
@Repository
@RequiredArgsConstructor
public class FcmTokenRepositoryAdapter implements FcmTokenRepository {

    private final FcmTokenJpaRepository jpaRepository;

    /**
     * {@code save}는 자기 트랜잭션에서 INSERT를 바로 보낸다(IDENTITY 키). 같은 토큰이 먼저 커밋됐으면
     * {@code uk_fcm_token_fcm_token} 위반이 여기서 나고, 그 트랜잭션은 이미 롤백된 뒤라 호출자가 새로 읽을 수 있다.
     *
     * <p>JPA 경로에서 Spring은 UNIQUE 위반을 {@code DuplicateKeyException}이 아니라 일반
     * {@link DataIntegrityViolationException}으로 바꾼다(PostgreSQL 실측). 그래서 Hibernate가 판정한 제약 종류로 가린다.
     * 이 표의 UNIQUE는 토큰 하나뿐이고 id는 IDENTITY라 겹치지 않는다. NOT NULL 같은 다른 위반은 그대로 던진다.
     *
     * <p>회원을 옮기려고 읽은 행을 그사이 발송 쪽이 지웠으면({@link #deleteByFcmToken}) Hibernate가 낙관적 락 실패를 던진다.
     * 이것도 경합에서 진 것이라 같은 예외로 알리고, 호출자가 다시 읽으면 새 행으로 등록된다.
     */
    @Override
    public FcmToken save(FcmToken fcmToken) {
        try {
            return FcmTokenMapper.toDomain(jpaRepository.save(FcmTokenMapper.toEntity(fcmToken)));
        } catch (DataIntegrityViolationException e) {
            if (isUniqueViolation(e)) {
                throw new DuplicateFcmTokenException(e);
            }
            throw e;
        } catch (OptimisticLockingFailureException e) {
            throw new DuplicateFcmTokenException(e);
        }
    }

    private static boolean isUniqueViolation(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE;
            }
        }
        return false;
    }

    @Override
    public Optional<FcmToken> findByFcmToken(String fcmToken) {
        return jpaRepository.findByFcmToken(fcmToken).map(FcmTokenMapper::toDomain);
    }

    @Override
    public List<FcmToken> findAllByMemberId(Long memberId) {
        return jpaRepository.findAllByMemberId(memberId).stream().map(FcmTokenMapper::toDomain).toList();
    }

    @Override
    public void deleteByFcmToken(String fcmToken) {
        jpaRepository.deleteByFcmToken(fcmToken);
    }
}
