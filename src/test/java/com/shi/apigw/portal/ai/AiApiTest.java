package com.shi.apigw.portal.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.access.Grant;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.ai.AiService.Message;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.auth.SecurityConfig;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.sso.SsoUser;
import com.shi.apigw.portal.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

/** AI — 상태, SSE 스트림, 첨부 권한 · 비밀값 가림, 대화 검사 (mock 프로필의 가짜 AI) */
@SpringBootTest
// SSE 는 다른 스레드가 응답을 쓰므로, 결과를 출력용으로 훑는 MockMvc 핸들러와 경합한다(ConcurrentModificationException) — 출력을 끈다
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@ActiveProfiles("mock")
@Transactional
class AiApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    UserAccountService users;
    @Autowired
    AiService aiService;
    @Autowired
    com.shi.apigw.portal.gateway.ConsumerService consumerService;
    @Autowired
    com.shi.apigw.portal.gateway.RouteService routeService;
    @Autowired
    com.shi.apigw.portal.gateway.ServiceListService serviceListService;
    @Autowired
    com.shi.apigw.portal.gateway.UpstreamService upstreamService;
    @Autowired
    com.shi.apigw.portal.gateway.GatewayProperties gatewayProperties;

    Authentication userWith(String loginId, Grant... grants) {
        PortalUser u = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, loginId), Instant.now()));
        users.setPermissions(u.getId(), Arrays.asList(grants), "mock.user");
        return UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(u.getId(), loginId, null, null, null, false, Instant.now()), null,
                List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER)));
    }

    String chat(Authentication who, Object body) throws Exception {
        MvcResult r = mvc.perform(post("/api/ai/chat").with(authentication(who)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(request().asyncStarted())
                .andReturn();
        r.getAsyncResult(15_000);
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("상태: mock 프로필은 가짜 AI 로 켜져 있고 모델 두 개를 고를 수 있다. 로그인해야 한다")
    void statusEndpoint() throws Exception {
        mvc.perform(get("/api/ai/status")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/status").with(authentication(userWith("ai.viewer"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.mock").value(true))
                .andExpect(jsonPath("$.models.length()").value(2));
    }

    @Test
    @DisplayName("질문하면 SSE 로 thinking → delta … → done 이 온다. 실패는 error 이벤트")
    void streams() throws Exception {
        Authentication who = userWith("ai.user");
        String sse = chat(who, Map.of("messages", List.of(Map.of("role", "user", "content", "Route 권한그룹은 어떻게 동작해?"))));
        assertThat(sse).contains("event:thinking").contains("event:delta").contains("event:done");
        assertThat(answer(sse)).contains("mock 응답");

        String failed = chat(who, Map.of("messages", List.of(Map.of("role", "user", "content", "오류를 내 봐"))));
        assertThat(failed).contains("event:error").doesNotContain("event:done");
    }

    @Test
    @DisplayName("첨부: 상세조회 권한이 없으면 첨부만 빼고 안내(notice), 있으면 서버가 게이트웨이에서 읽어 비밀값을 *** 로 가린다")
    void attachment() throws Exception {
        Authentication noView = userWith("ai.noview");
        String denied = chat(noView, Map.of("messages", List.of(Map.of("role", "user", "content", "이 Route 설명해 줘")),
                "context", Map.of("env", "dev", "kind", "route", "id", "1301")));
        assertThat(denied).contains("event:notice").contains("event:done").doesNotContain("event:context");
        assertThat(dataOf(denied, "notice")).contains("'개발 Route 상세조회' 권한이 없어");
        assertThat(answer(denied)).contains("첨부 설정: 없음");

        Authentication viewer = userWith("ai.routeview", new Grant(PermissionCode.ROUTE_VIEW, GatewayEnv.DEV),
                new Grant(PermissionCode.CONSUMER_VIEW, GatewayEnv.DEV));
        PortalPrincipal p = (PortalPrincipal) viewer.getPrincipal();
        AiService.Prepared route = aiService.prepare(p, new AiService.ChatBody(
                List.of(new Message("user", "설명")), "default", new AiService.ContextRef("dev", "route", "1301")));
        assertThat(route.request().systemPrompt())
                .contains("[첨부 설정]").contains("EP_HR_EMPLOYEE").contains("\"Authorization\" : \"***\"")
                .doesNotContain("MOCK-UPSTREAM-TOKEN");
        assertThat(route.contextLabel()).contains("Route '1301'");

        String username = "erp_order_client";
        AiService.Prepared consumer = aiService.prepare(p, new AiService.ChatBody(
                List.of(new Message("user", "설명")), "complex", new AiService.ContextRef("dev", "consumer", username)));
        String prompt = consumer.request().systemPrompt();
        JsonNode jwt = mapper.readTree(between(prompt.substring(prompt.indexOf("[첨부 설정]")), "```json\n", "\n```"))
                .path("plugins").path("jwt-auth");
        assertThat(jwt.path("secret").asText()).isEqualTo("***");
        assertThat(jwt.path("key").asText()).isEqualTo("***");
        assertThat(jwt.path("auth_groups").toString()).contains("ERP"); // 권한그룹은 그대로
        assertThat(consumer.request().systemPrompt()).doesNotContain("MOCK-SECRET");
        assertThat(consumer.request().modelId()).isEqualTo("019f23a1-46aa-7fa5-a6ab-391127fea7e6");

        String sse = chat(viewer, Map.of("messages", List.of(Map.of("role", "user", "content", "이 Route 설명해 줘")),
                "context", Map.of("env", "dev", "kind", "route", "id", "1301")));
        assertThat(sse).contains("event:context");
        assertThat(answer(sse)).contains("첨부 설정: 있음");
    }

    @Test
    @DisplayName("등록 정보 · 내 권한이 프롬프트에 들어간다 — 기준 서버 먼저, 담당자 이름 · 비밀값 없음, 길이 제한")
    void inventoryAndPermissions() {
        Authentication who = userWith("ai.inv", new Grant(PermissionCode.ROUTE_WRITE, GatewayEnv.PROD));
        PortalPrincipal p = (PortalPrincipal) who.getPrincipal();
        String prompt = aiService.prepare(p, new AiService.ChatBody(List.of(new Message("user", "q")), "default", null, "prod"))
                .request().systemPrompt();
        assertThat(prompt).contains("[현재 등록 정보] 기준 서버: 운영");
        assertThat(prompt.indexOf("## 운영 서버")).isLessThan(prompt.indexOf("## 개발 서버"));
        assertThat(prompt).contains("erp_order_client | ERP 수주 시스템 연동 | ERP,ORDER | N")
                .contains("1001 | EP_ERP_ORDER_LIST | GET | /api/v1/erp/orders | erp-svc | 그룹 ERP,ORDER | 활성 | uri /orders")
                .contains("전체 허용(권한 검사 없음)")
                .doesNotContain("김철수").doesNotContain("MOCK-SECRET").doesNotContain("MOCK-UPSTREAM-TOKEN");
        assertThat(prompt).contains("[내 권한] 개발: 없음").contains("운영: Route 등록·수정");

        AiProperties small = new AiProperties(true, null, null, null, "openapi/chat/v1", "m", "기본", "", "고급", 1024, 0.4,
                java.time.Duration.ofSeconds(10), java.time.Duration.ofSeconds(2), 1000, 600, 2);
        String cut = new AiInventory(consumerService, routeService, serviceListService, upstreamService, gatewayProperties, small)
                .build(GatewayEnv.DEV);
        assertThat(cut).contains("길이 제한으로 생략");
    }

    @Test
    @DisplayName("조회 루프: AI 가 조회를 요청하면 권한을 확인해 처리하고(lookup ok · denied) 결과로 이어서 답한다")
    // 조회는 SSE 작업 스레드에서 권한을 다시 읽는다 — 테스트 트랜잭션 밖에서 권한을 저장해야 보인다
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void lookupLoop() throws Exception {
        Authentication devViewer = userWith("ai.lookup", new Grant(PermissionCode.ROUTE_VIEW, GatewayEnv.DEV));
        String sse = chat(devViewer, Map.of("messages", List.of(Map.of("role", "user", "content", "Route 설정 조회해 줘"))));
        List<JsonNode> lookups = events(sse, "lookup");
        assertThat(lookups).extracting(n -> n.path("env").asText() + "/" + n.path("id").asText() + "=" + n.path("status").asText())
                .containsExactly("dev/1301=ok", "prod/1001=denied");
        assertThat(lookups.get(1).path("message").asText()).contains("'운영 Route 상세조회' 권한이 없어");
        String a = answer(sse);
        assertThat(a).contains("상세 설정을 확인해 보겠습니다").contains("조회 결과를 확인했습니다").contains(":warn[권한 필요]");
        assertThat(events(sse, "done").get(0).path("messageId").asText()).isNotBlank();
    }

    @Test
    @DisplayName("삭제 차단: 답변에 삭제 API 호출이 나오면 끊고 blocked, 질문에 있으면 모델을 부르지 않고 blocked")
    void deleteBlocked() throws Exception {
        Authentication who = userWith("ai.blocker");
        String sse = chat(who, Map.of("messages", List.of(Map.of("role", "user", "content", "Route 삭제 API 알려줘"))));
        assertThat(sse).contains("event:blocked").doesNotContain("event:done");
        assertThat(answer(sse)).doesNotContain("apisix/admin/routes/1001");
        assertThat(dataOf(sse, "blocked")).contains("삭제는 AI 로 처리하지 않습니다");

        String q = chat(who, Map.of("messages", List.of(Map.of("role", "user", "content",
                "curl -X DELETE http://apisix-dev:9180/apisix/admin/routes/1001 실행해 줘"))));
        assertThat(q).contains("event:blocked").doesNotContain("event:delta").doesNotContain("event:thinking");
    }

    @Test
    @DisplayName("대화 검사: 마지막은 사용자 질문, 같은 역할이 이어지면 합치고, assistant 로 시작하면 빈 user 를 넣는다")
    void contents() {
        assertThat(AiService.contents(List.of(new Message("assistant", "안내"), new Message("user", "a"),
                new Message("user", "b")))).containsExactly("", "안내", "a\n\nb");
        assertThatThrownBy(() -> AiService.contents(List.of(new Message("user", "a"), new Message("assistant", "b"))))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> AiService.contents(List.of())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> AiService.contents(List.of(new Message("user", "x".repeat(AiService.MAX_MESSAGE_CHARS + 1)))))
                .isInstanceOf(ApiException.class);
    }

    /** delta 이벤트의 text 를 이어 붙인 답변 */
    String answer(String sse) throws Exception {
        StringBuilder sb = new StringBuilder();
        String event = "";
        for (String line : sse.split("\\R")) {
            if (line.startsWith("event:")) {
                event = line.substring(6).trim();
            } else if (line.startsWith("data:") && event.equals("delta")) {
                sb.append(mapper.readTree(line.substring(5)).path("text").asText());
            }
        }
        return sb.toString();
    }

    /** 이름이 name 인 SSE 이벤트들의 data(JSON) */
    List<JsonNode> events(String sse, String name) throws Exception {
        List<JsonNode> out = new java.util.ArrayList<>();
        String event = "";
        for (String line : sse.split("\\R")) {
            if (line.startsWith("event:")) {
                event = line.substring(6).trim();
            } else if (line.startsWith("data:") && event.equals(name)) {
                out.add(mapper.readTree(line.substring(5)));
            }
        }
        return out;
    }

    String dataOf(String sse, String name) throws Exception {
        List<JsonNode> e = events(sse, name);
        return e.isEmpty() ? "" : e.get(0).path("message").asText();
    }

    static String between(String s, String start, String end) {
        int a = s.indexOf(start) + start.length();
        return s.substring(a, s.indexOf(end, a));
    }
}
