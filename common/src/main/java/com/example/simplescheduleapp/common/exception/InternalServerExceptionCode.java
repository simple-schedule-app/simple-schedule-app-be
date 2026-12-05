package com.example.simplescheduleapp.common.exception;

import lombok.Getter;

@Getter
public enum InternalServerExceptionCode implements ExceptionCode {

    UNKNOWN_EXCEPTION(ErrorKind.INTERNAL_SERVER_ERROR, "ISE1", "알 수 없는 예외가 발생했습니다."),
    EXTERNAL_API_ERROR(ErrorKind.INTERNAL_SERVER_ERROR, "ISE2", "API 호출 중 예외가 발생했습니다."),
    INVALID_INPUT_VALUE(ErrorKind.BAD_REQUEST, "ISE3", "유효하지 않은 입력값입니다."),
    RESOURCE_NOT_FOUND(ErrorKind.NOT_FOUND, "ISE4", "요청한 경로를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(ErrorKind.METHOD_NOT_ALLOWED, "ISE5", "지원하지 않는 HTTP 메서드입니다."),
    UNSUPPORTED_MEDIA_TYPE(ErrorKind.UNSUPPORTED_MEDIA_TYPE, "ISE6", "지원하지 않는 요청 본문 형식입니다."),
    NOT_ACCEPTABLE(ErrorKind.NOT_ACCEPTABLE, "ISE7", "요청한 응답 형식을 제공할 수 없습니다."),
    ;

    private final ErrorKind kind;
    private final String code;
    private final String message;

    InternalServerExceptionCode(ErrorKind kind, String code, String message) {
        this.kind = kind;
        this.code = code;
        this.message = message;
    }
}
