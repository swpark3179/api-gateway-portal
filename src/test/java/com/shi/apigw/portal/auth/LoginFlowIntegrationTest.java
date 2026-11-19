package com.shi.apigw.portal.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.support.AgentResponse;
import com.shi.apigw.portal.support.AgentWebSocketClient;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/**
 * 실제 서버를 띄워 브라우저가 하는 일을 그대로 재현한다:
 * SSO 설정(+CSRF 쿠키) → mock Knox Agent(WebSocket) → /api/auth/login → 세션으로 API 호출 → 로그아웃
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mock")
class LoginFlowIntegrationTest {

    static final Duration TIMEOUT = Duration.ofSeconds(5);

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    CookieManager cookies;
    HttpClient http;

    @BeforeEach
    void setUp() {
        cookies = new CookieManager();
        http = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(TIMEOUT).build();
    }

    @Test
    @DisplayName("Knox SSO 로그인 → 세션으로 Consumer 조회·관리자 API → 로그아웃")
    void endToEnd() throws Exception {
        // 1) SSO 설정 조회 — CSRF 쿠키도 함께 받는다
        HttpResponse<String> config = send(get("/api/auth/config"));
        assertThat(config.statusCode()).isEqualTo(200);
        JsonNode cfg = objectMapper.readTree(config.body());
        assertThat(csrfCookie()).isNotBlank();

        // 2) 로컬 Knox Agent(mock) 에 암호화된 사용자 정보 요청
        AgentResponse agent = AgentResponse.parse(objectMapper, AgentWebSocketClient.request(HttpClient.newHttpClient(),
                URI.create("ws://localhost:" + port + cfg.path("agentUrl").asText()),
                AgentWebSocketClient.getKnoxSsoRequest(cfg.path("systemId").asText()), TIMEOUT));
        assertThat(agent.result()).isEqualTo("success");

        // 3) CSRF 헤더 없이 로그인하면 거부
        assertThat(send(postJson("/api/auth/login", Map.of("key", agent.key(), "userInfo", agent.userInfo()), false))
                .statusCode()).isEqualTo(403);

        // 4) 로그인
        String csrfBefore = csrfCookie();
        HttpResponse<String> login = send(postJson("/api/auth/login",
                Map.of("key", agent.key(), "userInfo", agent.userInfo()), true));
        assertThat(login.statusCode()).isEqualTo(200);
        JsonNode me = objectMapper.readTree(login.body());
        assertThat(me.path("loginId").asText()).isEqualTo("mock.user");
        assertThat(me.path("name").asText()).isEqualTo("홍길동");
        assertThat(me.path("admin").asBoolean()).isTrue();
        assertThat(csrfCookie()).isNotEqualTo(csrfBefore); // 로그인하면 CSRF 토큰이 바뀐다

        // 5) 세션으로 API 호출
        assertThat(send(get("/api/auth/me")).statusCode()).isEqualTo(200);
        HttpResponse<String> consumers = send(get("/api/gateways/dev/consumers"));
        assertThat(consumers.statusCode()).isEqualTo(200);
        assertThat(consumers.body()).contains("erp_order_client").doesNotContain("must-not-leak");
        assertThat(send(get("/api/admin/users")).body()).contains("\"loginId\":\"mock.user\"");

        // 6) 변조한 암호문은 401
        String tampered = agent.userInfo().substring(0, agent.userInfo().length() - 8) + "AAAAAAA=";
        assertThat(send(postJson("/api/auth/login", Map.of("key", agent.key(), "userInfo", tampered), true))
                .statusCode()).isEqualTo(401);

        // 7) 로그아웃 후에는 401
        assertThat(send(postJson("/api/auth/logout", Map.of(), true)).statusCode()).isEqualTo(204);
        assertThat(send(get("/api/auth/me")).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("화면 경로는 index.html 로 넘긴다 (프론트 빌드가 없으면 404 이지만 401/403 은 아니다)")
    void spaRoutesArePublic() throws Exception {
        int code = send(get("/consumers")).statusCode();
        assertThat(code).isIn(200, 404);
    }

    // ------------------------------------------------------------------------------------------

    private String csrfCookie() {
        return cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue)
                .reduce((a, b) -> b)
                .orElse(null);
    }

    private HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).GET().build();
    }

    private HttpRequest postJson(String path, Object body, boolean withCsrf) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (withCsrf) {
            b.header("X-XSRF-TOKEN", csrfCookie());
        }
        return b.build();
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
