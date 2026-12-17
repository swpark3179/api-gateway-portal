package com.shi.apigw.portal.oas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.HashMap;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** 새 Route with Spec — 권한(OAS_IMPORT · OAS_ROUTE_CREATE), 스펙 읽기, mock 게이트웨이 erp-svc 의 Route 와 비교, 등록 후 재비교 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Transactional
class OasApiTest {

    static final String OAS = "/api/gateways/dev/oas";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    UserAccountService users;
    @Autowired
    MockApisixGateway gateway;
    @Autowired
    List<CachedListService<?>> listCaches;

    @BeforeEach
    @AfterEach
    void resetGateway() {
        gateway.reset();
        listCaches.forEach(c -> Arrays.stream(GatewayEnv.values()).forEach(c::evict));
    }

    Authentication userWith(String loginId, Grant... grants) {
        PortalUser u = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, loginId), Instant.now()));
        users.setPermissions(u.getId(), Arrays.asList(grants), "mock.user");
        return UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(u.getId(), loginId, null, null, null, false, Instant.now()), null,
                List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER)));
    }

    static Grant dev(PermissionCode c) {
        return new Grant(c, GatewayEnv.DEV);
    }

    ResultActions call(MockHttpServletRequestBuilder req, Authentication who, Object body) throws Exception {
        if (body != null) {
            req = req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(req.with(authentication(who)).with(csrf()));
    }

    JsonNode body(ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    String spec() throws Exception {
        return new String(getClass().getResourceAsStream("/oas/erp-openapi.yaml").readAllBytes(), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("화면 준비 API 는 누구나 (권한 여부 + Service 목록), 스펙 읽기·비교는 OAS_IMPORT 가 있어야 한다 (환경별)")
    void permissions() throws Exception {
        Authentication nobody = userWith("nobody");
        JsonNode ctx = body(call(get(OAS), nobody, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.canImport").value(false)));
        JsonNode erp = null;
        for (JsonNode s : ctx.path("services")) {
            if (s.path("id").asText().equals("erp-svc")) {
                erp = s;
            }
        }
        assertThat(erp).isNotNull();
        assertThat(erp.path("namePrefix").asText()).isEqualTo("EP_ERP_");
        assertThat(erp.path("pathPrefix").asText()).isEqualTo("/api/v1/erp");
        assertThat(ctx.path("canSpecCreate").asBoolean()).isFalse();
        assertThat(erp.path("specUrl").asText()).isEqualTo("http://erp.internal/v3/api-docs");
        call(post(OAS + "/parse"), nobody, Map.of("spec", spec())).andExpect(status().isForbidden());

        Authentication prodOnly = userWith("prod.only", new Grant(PermissionCode.OAS_IMPORT, GatewayEnv.PROD));
        call(post(OAS + "/parse"), prodOnly, Map.of("spec", spec())).andExpect(status().isForbidden());
        call(post("/api/gateways/prod/oas/parse"), prodOnly, Map.of("spec", spec())).andExpect(status().isOk());
    }

    @Test
    @DisplayName("신규 등록 전용 권한(OAS_ROUTE_CREATE): 비교는 되고, 미등록 API 만 /oas/routes 로 등록 — 이미 등록된 경로·메서드는 409, Route API 직접 등록·수정은 403")
    void specCreateOnly() throws Exception {
        Authentication who = userWith("spec.creator", dev(PermissionCode.OAS_ROUTE_CREATE));
        call(get(OAS), who, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.canImport").value(true))
                .andExpect(jsonPath("$.canSpecCreate").value(true))
                .andExpect(jsonPath("$.routes.create").value(false))
                .andExpect(jsonPath("$.routes.write").value(false));
        JsonNode parsed = body(call(post(OAS + "/parse"), who, Map.of("spec", spec())).andExpect(status().isOk()));
        call(post(OAS + "/compare"), who, Map.of("serviceId", "erp-svc", "prefix", "/api/v1/erp",
                "ops", parsed.path("doc").path("ops"))).andExpect(status().isOk());

        Map<String, Object> invoices = Map.of("name", "EP_ERP_INVOICES", "uri", "/api/v1/erp/invoices", "methods", List.of("GET"),
                "service_id", "erp-svc", "status", 1, "plugins", Map.of("shi-auth", Map.of("allowed_groups", List.of("shiitpart"))));
        // Route API 로 직접 등록은 안 된다 ('Route 등록' 권한 없음)
        call(post("/api/gateways/dev/routes"), who, Map.of("resource", invoices)).andExpect(status().isForbidden());

        JsonNode created = body(call(post(OAS + "/routes"), who, Map.of("resource", invoices)).andExpect(status().isCreated()));
        assertThat(created.path("raw").path("name").asText()).isEqualTo("EP_ERP_INVOICES");
        assertThat(created.path("permissions").path("write").asBoolean()).isFalse();
        // 같은 API 를 또 등록하려 하면 이제 등록된 것 — 409
        call(post(OAS + "/routes"), who, Map.of("resource", invoices)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ALREADY_REGISTERED"));
        // 이미 Route 1001 이 받는 GET /api/v1/erp/orders — 409 (methods 를 비워도 같은 경로면 등록된 것)
        call(post(OAS + "/routes"), who, Map.of("resource", Map.of("name", "X", "uri", "/api/v1/erp/orders",
                "methods", List.of("GET"), "service_id", "erp-svc", "status", 1))).andExpect(status().isConflict());
        call(post(OAS + "/routes"), who, Map.of("resource", Map.of("name", "X", "uri", "/api/v1/erp/orders",
                "service_id", "erp-svc", "status", 1))).andExpect(status().isConflict());
        // service_id 가 없으면 400, 다른 서버는 권한 없음
        call(post(OAS + "/routes"), who, Map.of("resource", Map.of("name", "Y", "uri", "/api/v1/erp/y", "status", 1)))
                .andExpect(status().isBadRequest());
        call(post("/api/gateways/prod/oas/routes"), who, Map.of("resource", invoices)).andExpect(status().isForbidden());
        call(post(OAS + "/routes"), userWith("spec.nobody", dev(PermissionCode.OAS_IMPORT)), Map.of("resource", invoices))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("erp 스펙 비교: 이름 차이 · 와일드카드 일치 · 메서드가 달라 미등록 · 이름 중복 표시")
    void compare() throws Exception {
        Authentication who = userWith("importer", dev(PermissionCode.OAS_IMPORT), dev(PermissionCode.ROUTE_CREATE));
        JsonNode parsed = body(call(post(OAS + "/parse"), who, Map.of("spec", spec(), "fileName", "erp.yaml"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.kind").value("file"))
                .andExpect(jsonPath("$.doc.serverPrefix").value("/api/v1/erp")));

        JsonNode result = body(call(post(OAS + "/compare"), who, Map.of("serviceId", "erp-svc",
                "prefix", "/api/v1/erp", "ops", parsed.path("doc").path("ops"))).andExpect(status().isOk()));
        Map<String, JsonNode> rows = new HashMap<>();
        result.path("rows").forEach(r -> rows.put(r.path("method").asText() + " " + r.path("path").asText(), r));
        assertThat(result.path("routeCount").asInt()).isEqualTo(3);

        JsonNode list = rows.get("GET /orders");
        assertThat(list.path("verdict").asText()).isEqualTo("DIFF");
        assertThat(list.path("route").path("id").asText()).isEqualTo("1001");
        assertThat(list.path("changed").toString()).contains("name").doesNotContain("uri").doesNotContain("rewrite");
        assertThat(list.path("spec").path("name").asText()).isEqualTo("EP_ERP_orders");
        assertThat(list.path("spec").path("rewrite").asText()).isEqualTo("/orders");

        assertThat(rows.get("POST /orders").path("route").path("id").asText()).isEqualTo("1002");

        JsonNode detail = rows.get("GET /orders/{orderId}");
        assertThat(detail.path("route").path("id").asText()).isEqualTo("1003");
        assertThat(detail.path("wildcard").asBoolean()).isFalse();
        assertThat(detail.path("changed").toString()).doesNotContain("uri").doesNotContain("rewrite");
        assertThat(detail.path("siblings").asInt()).isEqualTo(1); // GET items 도 1003 에 걸린다

        JsonNode items = rows.get("GET /orders/{orderId}/items");
        assertThat(items.path("verdict").asText()).isEqualTo("DIFF");
        assertThat(items.path("wildcard").asBoolean()).isTrue();
        assertThat(items.path("spec").path("uri").asText()).isEqualTo("/api/v1/erp/orders/:orderId/items");

        // 1003 은 GET·PUT·DELETE 만 받는다 → PATCH 는 미등록
        assertThat(rows.get("PATCH /orders/{orderId}").path("verdict").asText()).isEqualTo("UNREGISTERED");
        JsonNode invoices = rows.get("GET /invoices");
        assertThat(invoices.path("verdict").asText()).isEqualTo("UNREGISTERED");
        assertThat(invoices.path("dupName").asBoolean()).isTrue(); // DELETE /invoices/{id} 와 같은 이름
        assertThat(invoices.path("spec").path("rewrite").asText()).isEqualTo("/invoices");
        assertThat(rows.get("DELETE /invoices/{invoiceId}").path("spec").path("rewriteRegex").toString())
                .isEqualTo("[\"^/api/v1/erp/invoices/(.*)\",\"/invoices/$1\"]");
        assertThat(result.path("counts").path("unregistered").asInt()).isEqualTo(3);

        // 스펙대로 등록하면 다음 비교에서 일치
        JsonNode s = invoices.path("spec");
        Map<String, Object> route = Map.of("name", s.path("name").asText(), "uri", s.path("uri").asText(),
                "desc", s.path("desc").asText(), "methods", List.of("GET"), "service_id", "erp-svc", "status", 1,
                "plugins", Map.of("proxy-rewrite", Map.of("uri", s.path("rewrite").asText()),
                        "shi-auth", Map.of("allowed_groups", List.of())));
        call(post("/api/gateways/dev/routes"), who, Map.of("resource", route)).andExpect(status().isCreated());
        JsonNode again = body(call(post(OAS + "/compare"), who, Map.of("serviceId", "erp-svc",
                "prefix", "/api/v1/erp", "ops", parsed.path("doc").path("ops"))).andExpect(status().isOk()));
        again.path("rows").forEach(r -> rows.put(r.path("method").asText() + " " + r.path("path").asText(), r));
        assertThat(rows.get("GET /invoices").path("verdict").asText()).isEqualTo("SAME");
        assertThat(again.path("counts").path("same").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 Service 의 Route 와는 비교하지 않는다. spec_url 이 없는 Service 는 파일을 올리라고 안내")
    void scopedToService() throws Exception {
        Authentication who = userWith("importer2", dev(PermissionCode.OAS_IMPORT));
        JsonNode parsed = body(call(post(OAS + "/parse"), who, Map.of("spec", spec())));
        JsonNode result = body(call(post(OAS + "/compare"), who, Map.of("serviceId", "mes-svc",
                "prefix", "/api/v1/erp", "ops", parsed.path("doc").path("ops"))).andExpect(status().isOk()));
        assertThat(result.path("counts").path("unregistered").asInt()).isEqualTo(result.path("rows").size());

        call(post(OAS + "/parse"), who, Map.of("serviceId", "mes-svc")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("spec_url")));
        call(post(OAS + "/compare"), who, Map.of("serviceId", "nope", "ops", parsed.path("doc").path("ops")))
                .andExpect(status().isNotFound());
        call(post(OAS + "/compare"), who, Map.of("serviceId", "erp-svc",
                "ops", List.of(Map.of("path", "/x", "method", "FETCH")))).andExpect(status().isBadRequest());
    }
}
