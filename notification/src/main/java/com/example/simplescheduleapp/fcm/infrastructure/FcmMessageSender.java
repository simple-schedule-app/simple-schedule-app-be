package com.example.simplescheduleapp.fcm.infrastructure;

import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.UnregisteredFcmTokenException;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Firebase 전송 어댑터. 벤더 SDK({@code FirebaseMessaging})는 이 infrastructure 계층에만 존재한다.
 * (기존 fcm.domain.service 위치에서 이동 — ADR-0002 Stage 1)
 */
@RequiredArgsConstructor
@Component
public class FcmMessageSender {

    private final FirebaseMessaging firebaseMessaging;

    public ApiFuture<String> sendFcmNotificationAsync(FcmToken fcmToken, String title, String body) {
        Notification notification = FcmUtils.createNotification(title, body);
        Message toSend = FcmUtils.buildMessage(fcmToken.getFcmToken(), notification);

        return ApiFutures.catchingAsync(
                firebaseMessaging.sendAsync(toSend),
                FirebaseMessagingException.class,
                e -> ApiFutures.immediateFailedFuture(translate(e)),
                MoreExecutors.directExecutor()
        );
    }

    /**
     * 토큰이 죽었다고 확정할 수 있는 코드는 UNREGISTERED뿐이다. SENDER_ID_MISMATCH는 서버의 Firebase 키를 잘못 배포해도
     * 모든 토큰에서 나오고, INVALID_ARGUMENT는 메시지 내용이 잘못돼도 나온다. 둘은 다른 실패처럼 재시도에 맡긴다.
     */
    private static Exception translate(FirebaseMessagingException e) {
        return e.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED
                ? new UnregisteredFcmTokenException(e)
                : e;
    }
}
