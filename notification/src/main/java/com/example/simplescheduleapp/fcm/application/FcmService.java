package com.example.simplescheduleapp.fcm.application;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import com.example.simplescheduleapp.fcm.application.port.out.FcmFailureRecorder;
import com.example.simplescheduleapp.fcm.domain.DuplicateFcmTokenException;
import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.FcmTokenRepository;
import com.example.simplescheduleapp.fcm.exception.FcmTokenExceptionCode;
import com.example.simplescheduleapp.fcm.infrastructure.FcmApiFutureCallback;
import com.example.simplescheduleapp.fcm.infrastructure.FcmMessageSender;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.common.util.concurrent.MoreExecutors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * FCM 전송 유스케이스.
 *
 * <p>실패는 {@link FcmFailureRecorder} 포트로 <b>보고만</b> 한다 — 어떤 기록으로 남길지는
 * notification 코어의 책임이다. 이전에는 여기서 {@code notification.domain}의
 * {@code FailedNotification}을 직접 만들어 저장해 슬라이스 순환을 만들었다. (ADR-0004)
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class FcmService {

    /** {@code fcm_token.fcm_token} 열 길이(varchar(255), V1). FCM 토큰은 이보다 짧다. */
    private static final int MAX_TOKEN_LENGTH = 255;

    private final FcmTokenRepository fcmTokenRepository;
    private final FcmFailureRecorder fcmFailureRecorder;
    private final FcmMessageSender fcmMessageSender;

    /**
     * 기기 토큰 등록: 토큰 기준 upsert (docs/plans/fcm-token-registration.md 4.1, 4.2).
     * 토큰 하나는 회원 하나, 회원 하나는 토큰 여럿이다. 앱이 포그라운드마다 같은 토큰을 보내므로 변화가 없으면 쓰지 않는다.
     *
     * <p>트랜잭션을 열지 않는다. 같은 토큰의 동시 등록에 지면 저장소의 그 시도만 롤백되고({@link DuplicateFcmTokenException}),
     * 새로 읽어 소유자를 맞춘다. 바깥 트랜잭션이 있으면 PostgreSQL이 위반 뒤 트랜잭션 전체를 abort해 다시 읽을 수 없다.
     *
     * <p>빈 토큰은 UNIQUE 하나를 모든 요청이 나눠 가져 회원 사이를 오가고, 열 길이를 넘는 토큰은 저장에서 500이 되므로 먼저 400으로 거절한다.
     */
    public void addFcmToken(Long memberId, String fcmToken) {
        if (fcmToken == null || fcmToken.isBlank() || fcmToken.length() > MAX_TOKEN_LENGTH) {
            throw new ApplicationException(FcmTokenExceptionCode.FCM_TOKEN_INVALID);
        }
        try {
            register(memberId, fcmToken);
        } catch (DuplicateFcmTokenException lostRace) {
            register(memberId, fcmToken);
        }
    }

    private void register(Long memberId, String fcmToken) {
        Optional<FcmToken> existing = fcmTokenRepository.findByFcmToken(fcmToken);
        if (existing.isEmpty()) {
            fcmTokenRepository.save(new FcmToken(memberId, fcmToken));
            log.info("FCM 토큰 등록: 신규. memberId={}", memberId);
            return;
        }
        FcmToken current = existing.get();
        if (current.isOwnedBy(memberId)) {
            log.debug("FCM 토큰 등록: 변화 없음. memberId={}, fcmId={}", memberId, current.getId());
            return;
        }
        fcmTokenRepository.save(current.reassignTo(memberId));
        log.info("FCM 토큰 등록: 회원 이동. fromMemberId={}, toMemberId={}, fcmId={}",
                current.getMemberId(), memberId, current.getId());
    }

    /**
     * 회원의 모든 기기로 보낸다. 토큰이 없으면 보낼 곳이 없는 것이지 실패가 아니다(4.3).
     * 기기마다 콜백이 따로 실패를 보고한다. 실패 기록에 토큰이 없어 재시도는 모든 기기로 다시 가는데, 토큰별 재시도는 2단계다.
     */
    public void sendFcmNotification(FcmSendRequest event) {
        List<FcmToken> fcmTokens = fcmTokenRepository.findAllByMemberId(event.targetId());
        if (fcmTokens.isEmpty()) {
            log.info("FCM 토큰이 없어 보내지 않는다. targetId: {}", event.targetId());
            return;
        }

        for (FcmToken fcmToken : fcmTokens) {
            ApiFuture<String> future = fcmMessageSender.sendFcmNotificationAsync(
                    fcmToken,
                    event.title(),
                    event.body()
            );
            FcmApiFutureCallback callback = new FcmApiFutureCallback(
                    event,
                    fcmToken.getFcmToken(),
                    fcmFailureRecorder
            );
            ApiFutures.addCallback(future, callback, MoreExecutors.directExecutor());
        }
    }

    /**
     * 실패한 알림을 다시 보낸다(콜백 없음). 모든 기기 전송이 끝나야 끝나고, 하나라도 실패하면 실패다.
     * 토큰이 없으면 이미 끝난 결과를 돌려준다. 호출자(재시도 서비스)는 성공으로 보고 실패 기록을 지운다(F6).
     */
    public ApiFuture<String> retryFcmNotification(FcmSendRequest event) {
        List<FcmToken> fcmTokens = fcmTokenRepository.findAllByMemberId(event.targetId());
        if (fcmTokens.isEmpty()) {
            log.info("재시도 대상에게 FCM 토큰이 없어 보내지 않고 실패 기록을 정리한다. targetId: {}", event.targetId());
            return ApiFutures.immediateFuture(null);
        }

        List<ApiFuture<String>> sends = new ArrayList<>(fcmTokens.size());
        for (FcmToken fcmToken : fcmTokens) {
            sends.add(fcmMessageSender.sendFcmNotificationAsync(
                    fcmToken,
                    event.title(),
                    event.body()
            ));
        }
        return ApiFutures.transform(
                ApiFutures.allAsList(sends),
                messageIds -> String.join(",", messageIds),
                MoreExecutors.directExecutor()
        );
    }
}
