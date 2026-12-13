package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * 게이트웨이 주소는 '포털 서버가 APISIX 를 부르는 주소'다.
 *
 * <ul>
 *   <li>server 프로필(Docker) 그대로 읽으면 기본값이 컨테이너 주소(api-gateway-dev:9080 …)다 — PC 에서 보는 외부 IP 가 아니다</li>
 *   <li>실제 컨테이너명 · 포트는 환경변수 · 설정 파일로 바꿀 수 있다</li>
 *   <li>브라우저 코드(frontend)는 APISIX 를 직접 부르지 않는다 — 포털의 /api 만 부른다</li>
 * </ul>
 */
class GatewayAddressTest {

    static GatewayProperties bind(Map<String, Object> overrides) throws IOException {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME); // 이 PC 의 환경변수 영향 없이
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        // 뒤에 넣은 것이 우선: application.yml < application-server.yml < 환경변수
        for (String file : List.of("application.yml", "application-server.yml")) {
            for (PropertySource<?> ps : loader.load(file, new ClassPathResource(file))) {
                env.getPropertySources().addFirst(ps);
            }
        }
        env.getPropertySources().addFirst(new MapPropertySource("overrides", overrides));
        return Binder.get(env).bind("portal.gateway", GatewayProperties.class).get();
    }

    @Test
    @DisplayName("server 프로필 기본값: 포털 서버가 부르는 컨테이너 주소 (외부 IP 아님)")
    void serverDefaultsAreContainerAddresses() throws IOException {
        GatewayProperties p = bind(Map.of());
        assertThat(p.env(GatewayEnv.DEV).adminBase()).isEqualTo("http://api-gateway-dev:9080/apisix/admin");
        assertThat(p.env(GatewayEnv.DEV).controlBase()).isEqualTo("http://api-gateway-dev:9090");
        assertThat(p.env(GatewayEnv.PROD).adminBase()).isEqualTo("http://api-gateway-prod:9080/apisix/admin");
        for (GatewayEnv e : GatewayEnv.values()) {
            assertThat(p.env(e).host()).doesNotMatch("\\d+\\.\\d+\\.\\d+\\.\\d+");
        }
    }

    @Test
    @DisplayName("실제 컨테이너명 · 포트는 환경변수로 바꾼다 (다른 서버의 운영 APISIX 는 그 서버 IP:포트)")
    void overridable() throws IOException {
        GatewayProperties p = bind(Map.of("APISIX_DEV_HOST", "api-gateway", "APISIX_DEV_ADMIN_PORT", "9180",
                "APISIX_PROD_HOST", "10.20.30.40", "APISIX_PROD_ADMIN_PORT", "7096"));
        assertThat(p.env(GatewayEnv.DEV).adminBase()).isEqualTo("http://api-gateway:9180/apisix/admin");
        assertThat(p.env(GatewayEnv.PROD).adminBase()).isEqualTo("http://10.20.30.40:7096/apisix/admin");
    }

    @Test
    @DisplayName("브라우저 코드는 APISIX 주소를 부르지 않는다 (포털 /api 만)")
    void browserNeverCallsApisix() throws IOException {
        Pattern direct = Pattern.compile("(https?://[^\\s\"'`]*(?::9080|:9180|:9090|/apisix/admin))|X-API-KEY");
        Path src = Path.of("frontend", "src");
        try (Stream<Path> files = Files.walk(src)) {
            List<String> hits = files.filter(f -> f.toString().matches(".*\\.(ts|tsx)$"))
                    .flatMap(f -> {
                        try {
                            return Files.readAllLines(f, StandardCharsets.UTF_8).stream()
                                    .filter(l -> direct.matcher(l).find())
                                    .map(l -> src.relativize(f) + ": " + l.trim());
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    })
                    .toList();
            assertThat(hits).isEmpty();
        }
    }
}
