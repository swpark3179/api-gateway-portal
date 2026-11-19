package com.shi.apigw.portal.sso;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
public class KnoxSsoConfig {

    /**
     * 실제 개인키로 동작하는 복호화기. (mock 프로필에서는 {@code MockKnoxAgentConfig} 가 테스트 키로 대체)
     */
    @Bean
    @Profile("!mock")
    public KnoxSsoDecryptor knoxSsoDecryptor(KnoxSsoProperties properties) {
        String key = properties.privateKey();
        if (key == null || key.isBlank()) {
            throw new IllegalStateException(
                    "knox.sso.private-key 가 설정되지 않았습니다. "
                            + "config/application-local.yml.example 을 config/application-local.yml 로 복사해 개인키를 입력하고 "
                            + "'local' 프로필로 실행하거나(환경변수 KNOX_SSO_PRIVATE_KEY 도 가능), "
                            + "개인키 없이 시연하려면 'mock' 프로필로 실행하세요.");
        }
        return new KnoxSsoDecryptor(key);
    }
}
