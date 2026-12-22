package com.example.simplescheduleapp.fcm.infrastructure;

import com.example.simplescheduleapp.fcm.domain.FcmToken;
import com.example.simplescheduleapp.fcm.domain.UnregisteredFcmTokenException;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.api.core.SettableApiFuture;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;

import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * Firebase 오류 코드 가운데 토큰이 죽었다고 확정하는 것은 UNREGISTERED 하나다.
 *
 * <p>SENDER_ID_MISMATCH를 같이 다루면, 서버의 Firebase 키를 잘못 배포했을 때 보내는 족족 멀쩡한 토큰이 지워진다.
 */
@DisplayName("FcmMessageSender 는")
class FcmMessageSenderTest {

    private final FirebaseMessaging firebaseMessaging = mock(FirebaseMessaging.class);
    private final FcmMessageSender sender = new FcmMessageSender(firebaseMessaging);

    private ApiFuture<String> sendFailingWith(Throwable error) {
        given(firebaseMessaging.sendAsync(any(Message.class))).willReturn(ApiFutures.immediateFailedFuture(error));
        return sender.sendFcmNotificationAsync(new FcmToken(1L, "device"), "제목", "내용");
    }

    private static FirebaseMessagingException firebaseError(MessagingErrorCode code) {
        FirebaseMessagingException error = mock(FirebaseMessagingException.class);
        given(error.getMessagingErrorCode()).willReturn(code);
        return error;
    }

    @DisplayName("UNREGISTERED 를 등록이 풀린 토큰 예외로 바꾼다")
    @Test
    void translatesUnregistered() {
        FirebaseMessagingException error = firebaseError(MessagingErrorCode.UNREGISTERED);

        assertThatThrownBy(sendFailingWith(error)::get)
                .isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(UnregisteredFcmTokenException.class).hasCause(error);
    }

    @DisplayName("다른 Firebase 오류는 그대로 돌려준다")
    @ParameterizedTest
    @NullSource
    @EnumSource(value = MessagingErrorCode.class, names = "UNREGISTERED", mode = EnumSource.Mode.EXCLUDE)
    void keepsOtherFirebaseErrors(MessagingErrorCode code) {
        FirebaseMessagingException error = firebaseError(code);

        assertThatThrownBy(sendFailingWith(error)::get).isInstanceOf(ExecutionException.class).cause().isSameAs(error);
    }

    @DisplayName("돌려준 결과를 취소하면 Firebase 전송까지 취소된다")
    @Test
    void cancellationReachesFirebase() {
        SettableApiFuture<String> pending = SettableApiFuture.create();
        given(firebaseMessaging.sendAsync(any(Message.class))).willReturn(pending);

        sender.sendFcmNotificationAsync(new FcmToken(1L, "device"), "제목", "내용").cancel(true);

        assertThat(pending.isCancelled()).isTrue();
    }

    @DisplayName("성공 결과는 그대로 돌려준다")
    @Test
    void keepsSuccess() throws Exception {
        given(firebaseMessaging.sendAsync(any(Message.class))).willReturn(ApiFutures.immediateFuture("message-id"));

        assertThat(sender.sendFcmNotificationAsync(new FcmToken(1L, "device"), "제목", "내용").get()).isEqualTo("message-id");
    }
}
