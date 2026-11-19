package com.shi.apigw.portal.ai;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * AI 설정 ({@code portal.ai.*}) — Samsung FabriX Chat API (FabrixSample2 와 같은 호출 방식).
 *
 * <p>키 값(client-key, openapi-token)은 이미지·저장소에 넣지 않는다. 서버에서는 마운트한
 * {@code config/application-server.yml}, PC 에서는 {@code config/application-local.yml} 에 적는다.
 *
 * @param mock              true 면 FabriX 를 부르지 않고 가짜 답변을 흘려 준다 (mock 프로필)
 * @param endpointUrl       FabriX 엔드포인트 (예: https://…/sds/trial/api-chat) — FABRIX_ENDPOINT_URL
 * @param clientKey         {@code x-fabrix-client} 헤더 값 (JWT) — FABRIX_CLIENT_KEY
 * @param openapiToken      {@code x-openapi-token} 헤더 값. "Bearer " 가 없으면 붙인다 — FABRIX_OPENAPI_TOKEN
 * @param prefixPath        Chat API 경로 (기본 openapi/chat/v1)
 * @param defaultModelId    기본 모델 GUID (빠르고 저렴) — FABRIX_DEFAULT_MODEL_ID
 * @param complexModelId    고급 모델 GUID (긴 문맥·복잡한 질문) — FABRIX_COMPLEX_MODEL_ID. 비우면 화면에 안 보인다
 * @param maxNewTokens      답변 최대 토큰 (gpt-oss 는 1024 미만이면 빈 답이 올 수 있다)
 * @param timeout           응답 전체 제한 시간
 * @param maxContextChars   첨부 설정(JSON) 최대 길이 — 넘으면 자른다
 * @param maxInventoryChars 시스템 프롬프트에 넣는 '현재 등록 정보' 최대 길이 — 넘으면 건수만 적는다
 * @param maxLookupRounds   답변 하나에서 AI 가 조회 액션으로 다시 물어볼 수 있는 횟수 (모델 호출은 최대 이 값 + 1)
 */
@ConfigurationProperties("portal.ai")
public record AiProperties(
        @DefaultValue("false") boolean mock,
        String endpointUrl,
        String clientKey,
        String openapiToken,
        @DefaultValue("openapi/chat/v1") String prefixPath,
        @DefaultValue("019a774a-c6ad-7518-b37c-d651c2696c66") String defaultModelId,
        @DefaultValue("기본 (gpt-oss-120b)") String defaultModelLabel,
        @DefaultValue("019f23a1-46aa-7fa5-a6ab-391127fea7e6") String complexModelId,
        @DefaultValue("고급 (GLM 5.2)") String complexModelLabel,
        @DefaultValue("4096") int maxNewTokens,
        @DefaultValue("0.4") double temperature,
        @DefaultValue("180s") Duration timeout,
        @DefaultValue("10s") Duration connectTimeout,
        @DefaultValue("24000") int maxContextChars,
        @DefaultValue("40000") int maxInventoryChars,
        @DefaultValue("2") int maxLookupRounds) {

    /** 호출에 필요한 값이 다 있는가 (없으면 화면에 AI 버튼을 띄우지 않는다) */
    public boolean configured() {
        return mock || (notBlank(endpointUrl) && notBlank(clientKey) && notBlank(openapiToken) && notBlank(defaultModelId));
    }

    /** "default" / "complex" → 모델 GUID. 모르는 값·빈 고급 모델이면 기본 모델 */
    public String modelId(String key) {
        if ("complex".equals(key) && notBlank(complexModelId)) {
            return complexModelId.trim();
        }
        return defaultModelId == null ? "" : defaultModelId.trim();
    }

    static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
