package com.example.simplescheduleapp.sse.application;

import com.example.simplescheduleapp.notification.application.event.NotificationRequest;
import com.example.simplescheduleapp.sse.application.port.out.SseMessagePublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@RequiredArgsConstructor
@Service
public class SseConnectionPublisher {

    private final SseMessagePublisher sseMessagePublisher;

    public void publishSseNotification(NotificationRequest message) {
        // 제목과 본문은 수신자만 볼 내용이라 로그에 남기지 않는다(길이만).
        log.info("Redis 를 통해 targetId: {} 에게 이벤트 발행 - title 길이: {}, body 길이: {}",
                message.targetId(), lengthOf(message.title()), lengthOf(message.body()));
        sseMessagePublisher.publish(message);
    }

    private static int lengthOf(String text) {
        return text == null ? 0 : text.length();
    }
}
