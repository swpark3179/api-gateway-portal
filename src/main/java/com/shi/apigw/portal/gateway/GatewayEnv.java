package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.shi.apigw.portal.web.ApiException;
import java.util.Locale;
import java.util.Optional;

/**
 * 관리 대상 APISIX 게이트웨이 환경.
 *
 * <p>API·DB·설정에서는 소문자 키({@code dev}/{@code prod})로 쓴다.
 * 설정의 {@code portal.gateway.envs.<key>} 와 권한의 {@code env} 열이 이 키를 쓴다.
 */
public enum GatewayEnv {
    DEV("dev", "개발"),
    PROD("prod", "운영");

    private final String key;
    private final String defaultLabel;

    GatewayEnv(String key, String defaultLabel) {
        this.key = key;
        this.defaultLabel = defaultLabel;
    }

    @JsonValue
    public String key() {
        return key;
    }

    public String defaultLabel() {
        return defaultLabel;
    }

    public static Optional<GatewayEnv> fromKey(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        for (GatewayEnv env : values()) {
            if (env.key.equals(v)) {
                return Optional.of(env);
            }
        }
        return Optional.empty();
    }

    /** JSON 역직렬화 / 경로 변수용. 모르는 값이면 400. */
    @JsonCreator
    public static GatewayEnv parse(String value) {
        return fromKey(value).orElseThrow(() -> ApiException.badRequest("알 수 없는 환경입니다: " + value));
    }
}
