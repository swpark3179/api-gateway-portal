package com.shi.apigw.portal.sso;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Knox SSO 설정 ({@code knox.sso.*}).
 *
 * @param systemId       Knox 에 등록된 시스템 ID. Agent 는 이 ID 에 등록된 공개키로 사용자 정보를 암호화한다.
 * @param agentUrl       브라우저가 접속할 Knox SSO Agent 주소. '/' 로 시작하면 현재 페이지 기준 상대 경로(mock 용).
 * @param agentTimeoutMs Agent 응답 대기 시간(ms)
 * @param privateKey     시스템 ID 에 대응하는 RSA 개인키 (Base64 PKCS#8). 저장소에 커밋 금지.
 * @param verifyClientIp 사용자 정보의 EP_LOGINIP(사용자 PC IP)와 요청 IP 가 같을 때만 로그인 허용.
 *                       다른 PC 로 암호문을 중계하는 공격을 막는다. 리버스 프록시 뒤라면
 *                       {@code server.forward-headers-strategy} 설정으로 실제 클라이언트 IP 가 보이게 해야 한다.
 *                       (docs/security-notes.md 참고)
 */
@ConfigurationProperties(prefix = "knox.sso")
public record KnoxSsoProperties(
        String systemId,
        @DefaultValue("wss://localhost:29283") String agentUrl,
        @DefaultValue("5000") int agentTimeoutMs,
        String privateKey,
        @DefaultValue("false") boolean verifyClientIp) {

    @Override
    public String toString() {
        // 개인키가 로그에 찍히지 않도록 마스킹
        return "KnoxSsoProperties[systemId=" + systemId + ", agentUrl=" + agentUrl
                + ", agentTimeoutMs=" + agentTimeoutMs
                + ", privateKey=" + (privateKey == null || privateKey.isBlank() ? "(none)" : "****")
                + ", verifyClientIp=" + verifyClientIp + "]";
    }
}
