package com.shi.apigw.portal.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 모든 API 오류 응답의 형태.
 *
 * @param error   기계가 읽는 오류 코드 (예: UNAUTHENTICATED, GATEWAY_UNREACHABLE, VALIDATION)
 * @param message 사용자에게 보여 줄 한국어 메시지
 * @param env     게이트웨이 오류일 때 해당 환경 (dev/prod)
 * @param details 검증 실패 항목 목록 (VALIDATION 일 때)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String error, String message, String env, List<String> details) {

    public ApiError(String error, String message) {
        this(error, message, null, null);
    }

    public ApiError(String error, String message, String env) {
        this(error, message, env, null);
    }
}
