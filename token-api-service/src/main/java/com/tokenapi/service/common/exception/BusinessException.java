package com.tokenapi.service.common.exception;

import org.springframework.http.HttpStatus;

/**
 * 业务异常，携带 HTTP 状态码和业务错误码。
 */
public class BusinessException extends RuntimeException {

    private final int        code;
    private final HttpStatus httpStatus;

    public BusinessException(int code, String message) {
        super(message);
        this.code       = code;
        this.httpStatus = HttpStatus.BAD_REQUEST;
    }

    public BusinessException(int code, String message, HttpStatus httpStatus) {
        super(message);
        this.code       = code;
        this.httpStatus = httpStatus;
    }

    // ── 常用工厂方法 ─────────────────────────────────────────────────────────

    public static BusinessException badRequest(String message) {
        return new BusinessException(400, message, HttpStatus.BAD_REQUEST);
    }

    public static BusinessException unauthorized(String message) {
        return new BusinessException(401, message, HttpStatus.UNAUTHORIZED);
    }

    public static BusinessException notFound(String message) {
        return new BusinessException(404, message, HttpStatus.NOT_FOUND);
    }

    public static BusinessException conflict(String message) {
        return new BusinessException(409, message, HttpStatus.CONFLICT);
    }

    public static BusinessException tooManyRequests(String message) {
        return new BusinessException(429, message, HttpStatus.TOO_MANY_REQUESTS);
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException(403, message, HttpStatus.FORBIDDEN);
    }

    public static BusinessException serviceUnavailable(String message) {
        return new BusinessException(503, message, HttpStatus.SERVICE_UNAVAILABLE);
    }

    public int getCode() {
        return code;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }
}
