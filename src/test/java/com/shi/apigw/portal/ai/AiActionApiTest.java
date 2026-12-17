package com.shi.apigw.portal.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.access.Grant;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.auth.SecurityConfig;
import com.shi.apigw.portal.gateway.CachedListService;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.MockApisixGateway;
import com.shi.apigw.portal.sso.SsoUser;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** AI 제안(수정 · 등록) 미리보기 · 저장 — 두 번의 권한 확인, 비밀값 보호, 동시 수정, 삭제 없음, 이력 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Transactional
class AiActionApiTest {

    static final String PREVIEW = "/api/ai/actions/preview";
    static final String APPLY = "/api/ai/actions/apply";
    static final Map<String, Object> ADD_ERP = Map.of("action", "update", "kind", "route", "env", "dev", "id", "1301",
            "patch", Map.of("plugins", Map.of("shi-auth", Map.of("allowed_groups", List.of("HR", "ERP")))), "summary", "ERP 허용");

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    UserAccountService users;
    @Autowired
    MockApisixGateway gateway;
    @Autowired
    AuditService audit;
    @Autowired
    List<CachedListService<?>> listCaches;

    @BeforeEach
    @AfterEach
    void reset() {
        gateway.reset();
        listCaches.forEach(c -> Arrays.stream(GatewayEnv.values()).forEach(c::evict));
    }

    record Who(Authentication auth, Long id) {
    }

    Who userWith(String loginId, Grant... grants) {
        PortalUser u = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, loginId), Instant.now()));
        users.setPermissions(u.getId(), Arrays.asList(grants), "mock.user");
        return new Who(UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(u.getId(), loginId, null, null, null, false, Instant.now()), null,
                List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER))), u.getId());
    }

    static Grant dev(PermissionCode c) {
        return new Grant(c, GatewayEnv.DEV);
    }

    ResultActions call(String path, Who who, Object body) throws Exception {
        return mvc.perform(post(path).with(authentication(who.auth())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    JsonNode body(ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("권한이 없으면 오류 대신 필요한 권한을 안내한다 (수정 = 상세조회 + Route 수정)")
    void deniedPreviewIsFriendly() throws Exception {
        JsonNode p = body(call(PREVIEW, userWith("act.nobody"), ADD_ERP).andExpect(status().isOk()));
        assertThat(p.path("allowed").asBoolean()).isFalse();
        assertThat(p.path("message").asText()).contains("'개발 Route 상세조회', '개발 Route 수정' 권한이 없어")
                .contains("포털 관리자에게 권한을 요청하세요");
        assertThat(p.path("missing")).hasSize(2);
        assertThat(p.path("after").isNull()).isTrue();
    }

    @Test
    @DisplayName("미리보기: 바뀌는 경로와 가린 전후 값 → 저장하면 반영되고 AI_ACTION 이력이 남는다")
    void previewAndApply() throws Exception {
        Who who = userWith("act.editor", dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_WRITE));
        JsonNode p = body(call(PREVIEW, who, ADD_ERP).andExpect(status().isOk()));
        assertThat(p.path("allowed").asBoolean()).isTrue();
        assertThat(p.path("changes").toString()).contains("plugins.shi-auth.allowed_groups");
        assertThat(p.path("errors")).isEmpty();
        assertThat(p.path("after").path("plugins").path("shi-auth").path("allowed_groups").toString()).isEqualTo("[\"HR\",\"ERP\"]");
        assertThat(p.toString()).doesNotContain("MOCK-UPSTREAM-TOKEN").contains("\"Authorization\":\"***\"");
        assertThat(p.path("link").asText()).isEqualTo("/routes/dev/1301");

        Map<String, Object> req = new java.util.HashMap<>(ADD_ERP);
        req.put("baseUpdateTime", p.path("baseUpdateTime").asLong());
        call(APPLY, who, req).andExpect(status().isOk()).andExpect(jsonPath("$.link").value("/routes/dev/1301"));
        JsonNode saved = gateway.get(GatewayEnv.DEV, "routes/1301").body();
        assertThat(saved.toString()).contains("\"allowed_groups\":[\"HR\",\"ERP\"]")
                .contains("MOCK-UPSTREAM-TOKEN"); // 가린 값이 아니라 원래 헤더가 그대로 남는다
        assertThat(audit.recent(10)).anyMatch(a -> a.action().equals("AI_ACTION") && a.target().equals("route:dev/1301")
                && a.detail().contains("ERP 허용"));
        assertThat(audit.recent(10)).anyMatch(a -> a.action().equals("ROUTE_UPDATE"));
    }

    @Test
    @DisplayName("저장 직전에 권한을 다시 본다 — 미리보기 뒤 권한이 회수되면 403, 그 사이 누가 바꿨으면 409")
    void recheckOnApply() throws Exception {
        Who who = userWith("act.revoked", dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_WRITE));
        JsonNode p = body(call(PREVIEW, who, ADD_ERP));
        Map<String, Object> req = new java.util.HashMap<>(ADD_ERP);
        req.put("baseUpdateTime", p.path("baseUpdateTime").asLong());

        users.setPermissions(who.id(), List.of(dev(PermissionCode.ROUTE_VIEW)), "mock.user");
        call(APPLY, who, req).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("'개발 Route 수정' 권한이 없어")));

        users.setPermissions(who.id(), List.of(dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_WRITE)), "mock.user");
        JsonNode raw = gateway.get(GatewayEnv.DEV, "routes/1301").body().path("value");
        com.fasterxml.jackson.databind.node.ObjectNode changed = raw.deepCopy();
        List.of("id", "create_time", "update_time").forEach(changed::remove);
        changed.put("desc", "다른 사람이 먼저 바꿈");
        gateway.put(GatewayEnv.DEV, "routes/1301", changed);
        call(APPLY, who, req).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("MODIFIED"));
    }

    @Test
    @DisplayName("비밀값 보호: *** 값이나 secret · Authorization 같은 키를 바꾸는 제안은 거절. 삭제 action 은 막는다")
    void guards() throws Exception {
        Who who = userWith("act.guard", dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_WRITE),
                dev(PermissionCode.CONSUMER_VIEW), dev(PermissionCode.CONSUMER_WRITE));
        call(PREVIEW, who, Map.of("action", "update", "kind", "route", "env", "dev", "id", "1301",
                "patch", Map.of("plugins", Map.of("proxy-rewrite", Map.of("headers", Map.of("set", Map.of("Authorization", "x")))))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("AI_SECRET"));
        call(PREVIEW, who, Map.of("action", "update", "kind", "consumer", "env", "dev", "id", "erp_order_client",
                "patch", Map.of("desc", "***")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("AI_SECRET"));
        call(PREVIEW, who, Map.of("action", "update", "kind", "consumer", "env", "dev", "id", "erp_order_client",
                "patch", Map.of("plugins", Map.of("jwt-auth", Map.of("secret", "new")))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("AI_SECRET"));
        call(PREVIEW, who, Map.of("action", "delete", "kind", "route", "env", "dev", "id", "1301"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("AI_DELETE_BLOCKED"));
        call(APPLY, who, Map.of("action", "delete", "kind", "route", "env", "dev", "id", "1301"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("AI_DELETE_BLOCKED"));
        assertThat(gateway.get(GatewayEnv.DEV, "routes/1301").body().toString()).contains("EP_HR_EMPLOYEE");
    }

    @Test
    @DisplayName("등록: Route 는 그대로, Consumer 는 secret 을 서버가 만든다 (모델이 쓴 secret 은 버림, 응답에도 없음)")
    void create() throws Exception {
        Map<String, Object> route = Map.of("action", "create", "kind", "route", "env", "dev", "summary", "송장",
                "resource", Map.of("name", "EP_ERP_INVOICE", "uri", "/api/v1/erp/invoices", "methods", List.of("GET"),
                        "service_id", "erp-svc", "status", 1));
        // Route 등록은 'Route 등록' 권한 — 'Route 수정' 만으로는 안 된다
        Who editorOnly = userWith("act.editor.only", dev(PermissionCode.ROUTE_WRITE));
        JsonNode denied = body(call(PREVIEW, editorOnly, route).andExpect(status().isOk()));
        assertThat(denied.path("allowed").asBoolean()).isFalse();
        assertThat(denied.path("message").asText()).contains("'개발 Route 등록' 권한이 없어");

        Who who = userWith("act.creator", dev(PermissionCode.ROUTE_CREATE), dev(PermissionCode.CONSUMER_WRITE));
        JsonNode p = body(call(PREVIEW, who, route).andExpect(status().isOk()));
        assertThat(p.path("allowed").asBoolean()).isTrue();
        assertThat(p.path("errors")).isEmpty();
        JsonNode applied = body(call(APPLY, who, route).andExpect(status().isOk()));
        assertThat(gateway.get(GatewayEnv.DEV, "routes/" + applied.path("id").asText()).body().toString()).contains("EP_ERP_INVOICE");

        Map<String, Object> consumer = Map.of("action", "create", "kind", "consumer", "env", "dev",
                "resource", Map.of("username", "ai_new_client", "desc", "AI 로 등록",
                        "plugins", Map.of("jwt-auth", Map.of("secret", "model-made-secret", "auth_groups", List.of("ERP")))));
        JsonNode cp = body(call(PREVIEW, who, consumer).andExpect(status().isOk()));
        assertThat(cp.path("after").path("plugins").path("jwt-auth").path("secret").asText()).isEqualTo("***");
        JsonNode ca = body(call(APPLY, who, consumer).andExpect(status().isOk()));
        assertThat(ca.toString()).doesNotContain("secret");
        JsonNode jwt = gateway.get(GatewayEnv.DEV, "consumers/ai_new_client").body().path("value").path("plugins").path("jwt-auth");
        assertThat(jwt.path("secret").asText()).matches("[0-9a-f]{32}").isNotEqualTo("model-made-secret");
        assertThat(jwt.path("key").asText()).isEqualTo("ai_new_client");
        assertThat(jwt.path("exp").asLong()).isEqualTo(86400);

        JsonNode dup = body(call(PREVIEW, who, consumer).andExpect(status().isOk()));
        assertThat(dup.path("errors").toString()).contains("이미 있습니다");
    }
}
