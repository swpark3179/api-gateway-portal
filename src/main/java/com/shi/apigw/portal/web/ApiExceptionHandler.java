package com.shi.apigw.portal.web;

import com.shi.apigw.portal.gateway.GatewayException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** API 오류를 {@link ApiError} JSON 으로 바꾼다. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> api(ApiException e) {
        return ResponseEntity.status(e.status()).body(new ApiError(e.error(), e.getMessage(), null, e.details()));
    }

    /**
     * 게이트웨이 오류. 설정 누락 503, 대상 없음 404, 입력 거절 400, 그 밖은 502.
     * 메시지에는 주소·키 같은 내부 정보를 넣지 않는다 (상세는 서버 로그).
     */
    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<ApiError> gateway(GatewayException e) {
        HttpStatus status = switch (e.kind()) {
            case NOT_CONFIGURED -> HttpStatus.SERVICE_UNAVAILABLE;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case GATEWAY_REJECTED -> HttpStatus.BAD_REQUEST;
            default -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status)
                .body(new ApiError(e.kind().name(), e.getMessage(), e.env() == null ? null : e.env().key()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<ApiError> badRequest(Exception e) {
        // JSON 역직렬화 중 GatewayEnv.parse 등이 던진 ApiException 은 원인으로 감싸져 온다
        Throwable cause = e.getCause();
        while (cause != null) {
            if (cause instanceof ApiException api) {
                return api(api);
            }
            cause = cause.getCause();
        }
        log.debug("bad request: {}", e.toString());
        return ResponseEntity.badRequest().body(new ApiError("BAD_REQUEST", "요청 형식이 올바르지 않습니다."));
    }
}
