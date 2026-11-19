package com.shi.apigw.portal.gateway;

/**
 * 게이트웨이 호출 실패. 원인별로 화면 안내가 달라서 {@link Kind} 로 구분한다.
 */
public class GatewayException extends RuntimeException {

    public enum Kind {
        /** Admin 키 또는 주소가 설정되지 않음 (포털 설정 문제) */
        NOT_CONFIGURED,
        /** 연결 실패 / 타임아웃 (네트워크, allow_admin, 게이트웨이 다운) */
        GATEWAY_UNREACHABLE,
        /** 401/403 — Admin 키가 틀렸거나 만료됨 */
        GATEWAY_AUTH,
        /** 404 — 대상이 없음 (이미 삭제됨) */
        NOT_FOUND,
        /** 400/409/422 — 게이트웨이가 요청 본문을 거절함 (스키마 검증 실패 등) */
        GATEWAY_REJECTED,
        /** 그 밖의 비정상 응답 */
        GATEWAY_ERROR
    }

    private final Kind kind;
    private final GatewayEnv env;

    public GatewayException(Kind kind, GatewayEnv env, String message) {
        super(message);
        this.kind = kind;
        this.env = env;
    }

    public GatewayException(Kind kind, GatewayEnv env, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.env = env;
    }

    public Kind kind() {
        return kind;
    }

    public GatewayEnv env() {
        return env;
    }
}
