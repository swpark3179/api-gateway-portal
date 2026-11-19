package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * APISIX 호출 창구. 실제 구현은 {@link HttpApisixGateway}, mock 프로필에서는 {@link MockApisixGateway}.
 *
 * <p>Admin API 메서드는 실패하면 {@link GatewayException} 을 던진다. 404 는 {@code NOT_FOUND},
 * 게이트웨이의 입력 검증 실패(400 등)는 {@code GATEWAY_REJECTED} 로 구분한다.
 */
public interface ApisixGateway {

    /** {@code GET {admin}/{path}} — 예: {@code consumers}, {@code upstreams/1} */
    Response get(GatewayEnv env, String path);

    /** {@code PUT {admin}/{path}} (본문 JSON). Consumer 는 생성·수정 모두 {@code PUT consumers}, 그 밖은 {@code PUT upstreams/{id}} */
    Response put(GatewayEnv env, String path, JsonNode body);

    /** {@code POST {admin}/{path}} — id 를 게이트웨이가 정하는 생성 ({@code POST upstreams}) */
    Response post(GatewayEnv env, String path, JsonNode body);

    /** {@code DELETE {admin}/{path}} */
    void delete(GatewayEnv env, String path);

    /**
     * Control API {@code GET {control}/{path}} (예: {@code v1/healthcheck}). 인증 헤더를 붙이지 않는다.
     * 상태 코드를 그대로 돌려준다 — 헬스체크의 404 는 "체커가 아직 없음" 이라 오류가 아니다.
     *
     * @throws GatewayException Control API 주소가 없거나(NOT_CONFIGURED) 연결 실패(GATEWAY_UNREACHABLE)
     */
    ControlResponse control(GatewayEnv env, String path);

    /**
     * @param body    응답 JSON
     * @param version {@code Server: APISIX/x.y.z} 헤더에서 읽은 버전 (없으면 null)
     */
    record Response(JsonNode body, String version) {
    }

    /** @param body JSON 이 아니면 null */
    record ControlResponse(int status, JsonNode body) {
    }
}
