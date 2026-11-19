package com.shi.apigw.portal.sso.mock;

import com.shi.apigw.portal.sso.KnoxSsoProperties;
import com.shi.apigw.portal.sso.KnoxSsoDecryptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * mock 프로필: 실제 Knox Agent / 실제 개인키 없이 전체 흐름을 시연·테스트한다.
 *
 * <ul>
 *   <li>기동 시 메모리에서 RSA-2048 키쌍 생성 (저장소에 키를 두지 않음)</li>
 *   <li>공개키 → mock agent 가 암호화에 사용, 개인키 → {@link KnoxSsoDecryptor} 가 복호화에 사용</li>
 *   <li>{@code ws://<host>/mock-knox-agent} 에 Agent 흉내 핸들러 등록</li>
 * </ul>
 */
@Configuration
@Profile("mock")
@EnableWebSocket
public class MockKnoxAgentConfig implements WebSocketConfigurer {

    public static final String MOCK_AGENT_PATH = "/mock-knox-agent";

    private static final Logger log = LoggerFactory.getLogger(MockKnoxAgentConfig.class);

    private final KnoxSsoProperties ssoProperties;
    private final MockAgentProperties mockProperties;
    private final ObjectMapper objectMapper;
    private final KeyPair keyPair;

    public MockKnoxAgentConfig(KnoxSsoProperties ssoProperties, MockAgentProperties mockProperties,
                               ObjectMapper objectMapper) throws NoSuchAlgorithmException {
        this.ssoProperties = ssoProperties;
        this.mockProperties = mockProperties;
        this.objectMapper = objectMapper;
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        this.keyPair = generator.generateKeyPair();
        log.warn("*** MOCK Knox SSO Agent 활성화: 테스트용 키쌍으로 동작합니다. 운영 환경에서 mock 프로필을 사용하지 마세요. ***");
    }

    @Bean
    public KeyPair mockKnoxKeyPair() {
        return keyPair;
    }

    @Bean
    public KnoxSsoDecryptor knoxSsoDecryptor() {
        return new KnoxSsoDecryptor(keyPair.getPrivate());
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Vite 개발 서버(http://localhost:5173)가 프록시로 붙을 때 Origin 이 달라지므로 localhost 만 추가 허용한다.
        registry.addHandler(new MockKnoxAgentHandler(objectMapper, keyPair.getPublic(),
                        ssoProperties.systemId(), mockProperties.userInfo()), MOCK_AGENT_PATH)
                .setAllowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*");
    }
}
