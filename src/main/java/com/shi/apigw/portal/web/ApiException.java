package com.shi.apigw.portal.web;

import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * 클라이언트에 {@code {error, message, details}} 로 돌려줄 오류.
 *
 * @see ApiExceptionHandler
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String error;
    private final List<String> details;

    public ApiException(HttpStatus status, String error, String message) {
        this(status, error, message, null);
    }

    public ApiException(HttpStatus status, String error, String message, List<String> details) {
        super(message);
        this.status = status;
        this.error = error;
        this.details = details == null ? null : List.copyOf(details);
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, "CONFLICT", message);
    }

    /** 입력 검증 실패 — details 에 항목별 사유 */
    public static ApiException validation(List<String> details) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                "입력값을 확인하세요. (" + details.size() + "건)", details);
    }

    public HttpStatus status() {
        return status;
    }

    public String error() {
        return error;
    }

    public List<String> details() {
        return details;
    }
}
