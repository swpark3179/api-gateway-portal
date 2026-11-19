package com.shi.apigw.portal.sso.mock;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * mock agent 가 돌려줄 가짜 사용자 정보 ({@code knox.sso.mock.user-info.*}).
 */
@ConfigurationProperties(prefix = "knox.sso.mock")
public record MockAgentProperties(Map<String, String> userInfo) {

    public MockAgentProperties {
        userInfo = userInfo == null ? new LinkedHashMap<>() : new LinkedHashMap<>(userInfo);
    }
}
