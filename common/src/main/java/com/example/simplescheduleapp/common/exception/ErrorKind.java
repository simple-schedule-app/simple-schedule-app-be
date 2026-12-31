package com.example.simplescheduleapp.common.exception;

/**
 * 예외의 의미 분류 — 전송 기술 중립 (ADR-0004 후속).
 *
 * <p>예외 코드는 "무엇이 잘못됐는가"(없음/충돌/권한 없음…)만 말하고, 그것이 HTTP 상태 코드로
 * 어떻게 표현되는지는 웹 어댑터({@link CommonExceptionHandler})가 결정한다. 덕분에 도메인·공유
 * 커널의 예외 코드가 Spring Web에 의존하지 않는다.
 *
 * <p>이름은 보편적 오류 분류를 따르며 의도적으로 HTTP 상태명과 1:1이다 — 매핑 실수 여지를
 * 없애고, 새 분류가 필요해지기 전까지는 추측성 추상화를 더하지 않는다.
 */
public enum ErrorKind {
    BAD_REQUEST,
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,
    CONFLICT,
    /** 경로는 있지만 그 메서드를 받지 않는다. HTTP 프로토콜 오류 전용, 아래 두 값과 같은 규칙. */
    METHOD_NOT_ALLOWED,
    /** 요청 본문 형식(Content-Type)을 읽을 수 없다. HTTP 프로토콜 오류 전용. */
    UNSUPPORTED_MEDIA_TYPE,
    /**
     * 클라이언트가 받겠다는 형식(Accept)으로 응답할 수 없다. HTTP 프로토콜 오류 전용.
     *
     * <p>위 세 값은 웹 어댑터({@link CommonExceptionHandler})가 Spring MVC의 프로토콜 예외를 옮길 때만 쓴다.
     * 도메인과 애플리케이션 예외 코드는 이 세 값을 쓰지 않는다. HTTP 밖 경로(Kafka 등)에서는 생길 수 없는
     * 분류라, 여기에 쓰이면 전송 기술 중립이라는 이 enum의 전제가 깨진다.
     */
    NOT_ACCEPTABLE,
    INTERNAL_SERVER_ERROR,
}
