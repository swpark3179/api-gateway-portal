package com.shi.apigw.portal.gateway;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * APISIX 게이트웨이 접속 설정 ({@code portal.gateway.*}).
 *
 * @param cacheTtl           목록을 환경별로 캐시하는 시간
 * @param minRefreshInterval '새로고침'(캐시 우회)을 허용하는 최소 간격 — 여러 사람이 연달아 눌러도 게이트웨이를 보호한다
 * @param connectTimeout     연결 타임아웃 (기존 매니저와 같은 5초)
 * @param readTimeout        요청 전체 타임아웃 (기존 매니저와 같은 20초)
 * @param envs               환경 키(dev/prod) → 접속 정보
 */
@ConfigurationProperties(prefix = "portal.gateway")
public record GatewayProperties(
        @DefaultValue("30s") Duration cacheTtl,
        @DefaultValue("5s") Duration minRefreshInterval,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("20s") Duration readTimeout,
        Map<String, EnvConfig> envs) {

    public GatewayProperties {
        envs = envs == null ? Map.of() : new LinkedHashMap<>(envs);
    }

    public EnvConfig env(GatewayEnv env) {
        return envs.get(env.key());
    }

    public String label(GatewayEnv env) {
        EnvConfig c = env(env);
        return c == null || c.label() == null || c.label().isBlank() ? env.defaultLabel() : c.label();
    }

    /**
     * 게이트웨이 하나의 접속 정보.
     *
     * <p>주소는 <b>포털 서버(백엔드)가 APISIX 를 부르는 주소</b>다 — 브라우저(사용자 PC)는 APISIX 에 직접 접속하지 않는다.
     * <b>호스트 + 포트</b>로 적는다. 서버(Docker)에서는 같은 네트워크의 <b>컨테이너명 + 컨테이너 안쪽 포트</b>
     * (예: api-gateway:9080), 포털을 PC 에서 띄워 개발할 때만 그 PC 에서 닿는 게이트웨이 서버 IP + 공개 포트를 넣는다.
     * <pre>
     *   Admin API   = {scheme}://{host}:{adminPort}/apisix/admin     (X-API-KEY 필요)
     *   Control API = {scheme}://{host}:{controlPort}/v1/...          (인증 없음 — 헬스체크 상태 등)
     * </pre>
     * 호스트·포트로 표현할 수 없는 주소(경로 접두사, 다른 호스트 등)는 {@code baseUrl} · {@code controlUrl} 로
     * 직접 적으면 그쪽이 우선한다.
     *
     * @param label       화면 표시 이름 (개발/운영)
     * @param scheme      http 또는 https (기본 http)
     * @param host        게이트웨이 호스트 — 서버에서는 APISIX 컨테이너명 · 서비스명 (예: api-gateway-dev)
     * @param adminPort   Admin API 포트 — 컨테이너 안쪽 포트 (APISIX 3.x 기본 9180, Admin 을 9080 에 열었으면 9080)
     * @param controlPort Control API 포트 (기본 9090). 비우면 Control API 를 쓰지 않는다
     * @param baseUrl     Admin API 주소를 통째로 지정 (선택, host/adminPort 보다 우선)
     * @param controlUrl  Control API 주소를 통째로 지정 (선택, host/controlPort 보다 우선)
     * @param adminKey    Admin API 키 ({@code X-API-KEY}). 저장소에 커밋 금지 — local 설정이나 환경변수로 넣는다.
     */
    public record EnvConfig(String label, @DefaultValue("http") String scheme, String host, Integer adminPort,
                            Integer controlPort, String baseUrl, String controlUrl, String adminKey) {

        /** Admin API 접두사 {@code .../apisix/admin}. 주소가 없으면 null */
        public String adminBase() {
            if (notBlank(baseUrl)) {
                return HttpApisixGateway.adminBase(baseUrl);
            }
            if (notBlank(host) && adminPort != null) {
                return HttpApisixGateway.adminBase(scheme() + "://" + host.trim() + ":" + adminPort);
            }
            return null;
        }

        /** Control API 접두사 (끝에 / 없음, /v1 은 호출하는 쪽이 붙인다). 설정이 없으면 null */
        public String controlBase() {
            String b = null;
            if (notBlank(controlUrl)) {
                b = controlUrl.trim();
                if (!b.startsWith("http://") && !b.startsWith("https://")) {
                    b = "http://" + b;
                }
            } else if (notBlank(host) && controlPort != null) {
                b = scheme() + "://" + host.trim() + ":" + controlPort;
            }
            if (b == null) {
                return null;
            }
            // /v1, /v1/healthcheck 까지 적은 경우를 흡수한다 (매니저 config.rs control_base)
            b = b.replaceAll("/+$", "");
            for (String suffix : new String[]{"/v1/healthcheck", "/v1"}) {
                if (b.endsWith(suffix)) {
                    b = b.substring(0, b.length() - suffix.length());
                }
            }
            return b.replaceAll("/+$", "");
        }

        @Override
        public String scheme() {
            return notBlank(scheme) ? scheme.trim().toLowerCase(java.util.Locale.ROOT) : "http";
        }

        public boolean configured() {
            return adminBase() != null && notBlank(adminKey);
        }

        private static boolean notBlank(String s) {
            return s != null && !s.isBlank();
        }

        @Override
        public String toString() {
            return "EnvConfig[label=" + label + ", admin=" + adminBase() + ", control=" + controlBase()
                    + ", adminKey=" + (adminKey == null || adminKey.isBlank() ? "(none)" : "****") + "]";
        }
    }
}
