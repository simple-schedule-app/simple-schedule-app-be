package com.example.simplescheduleapp.sse.infrastructure.redis;

import com.example.simplescheduleapp.notification.application.event.NotificationRequest;
import com.example.simplescheduleapp.sse.application.SseNotificationDeliveryService;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Slf4j
@RequiredArgsConstructor
@Component
public class RedisSseMessageSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final SseNotificationDeliveryService sseNotificationDeliveryService;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            NotificationRequest event = objectMapper.readValue(body, NotificationRequest.class);

            sseNotificationDeliveryService.deliver(
                    event.senderId(),
                    event.targetId(),
                    event.title(),
                    event.body()
            );
        } catch (Exception e) {
            // Redis 리스너 스레드의 경계다. 읽을 수 없는 메시지와 대체 경로의 실패(예: FCM 토큰 없음)가 여기서 한 번만
            // ERROR로 남는다. 밖으로 던지면 컨테이너가 받아 처리할 뿐 알림은 돌아오지 않는다.
            log.error("Redis 메시지 처리 실패: {} {}", e.getClass().getSimpleName(), e.getMessage());
        }
    }
}
