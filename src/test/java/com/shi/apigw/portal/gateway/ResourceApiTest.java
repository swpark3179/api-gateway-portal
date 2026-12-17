package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.access.Grant;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.auth.SecurityConfig;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Upstream · Service API — 목록 공개, 상세·등록·수정·삭제 권한(환경별), 저장 규칙, 헬스 상태 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Transactional
class ResourceApiTest {

    static final String ROUTES = "/api/gateways/dev/routes";
    static final String UP = "/api/gateways/dev/upstreams";
    static final String SVC = "/api/gateways/dev/services";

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
    java.util.List<CachedListService<?>> listCaches;

    /** mock 게이트웨이와 목록 캐시를 함께 처음 상태로 (캐시가 남으면 다른 테스트의 변경이 보인다) */
    @BeforeEach
    @AfterEach
    void resetGateway() {
        gateway.reset();
        listCaches.forEach(c -> java.util.Arrays.stream(GatewayEnv.values()).forEach(c::evict));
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

    ResultActions call(MockHttpServletRequestBuilder req, Authentication who) throws Exception {
        return mvc.perform(req.with(authentication(who)).with(csrf()));
    }

    MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) throws Exception {
        return req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }

    JsonNode body(ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Route 등록과 수정은 다른 권한: 'Route 등록' 만으로는 수정 403, 'Route 수정' 만으로는 등록 403. 목록 권한에 create 가 따로 온다")
    void routeCreateAndUpdateSplit() throws Exception {
        Map<String, Object> newRoute = Map.of("name", "EP_SPLIT", "uri", "/api/v1/split", "service_id", "erp-svc", "status", 1);

        Authentication creator = userWith("route.creator", dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_CREATE));
        call(get(ROUTES), creator).andExpect(jsonPath("$.permissions.create").value(true))
                .andExpect(jsonPath("$.permissions.write").value(false));
        call(json(post(ROUTES), Map.of("resource", newRoute)), creator).andExpect(status().isCreated());
        ObjectNode raw = (ObjectNode) body(call(get(ROUTES + "/1001"), creator).andExpect(status().isOk())).get("raw");
        raw.put("desc", "고침");
        call(json(put(ROUTES + "/1001"), Map.of("resource", raw)), creator).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("'Route 수정' 권한이 없습니다")));

        Authentication updater = userWith("route.updater", dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_WRITE));
        call(get(ROUTES), updater).andExpect(jsonPath("$.permissions.create").value(false))
                .andExpect(jsonPath("$.permissions.write").value(true));
        call(json(put(ROUTES + "/1001"), Map.of("resource", raw)), updater).andExpect(status().isOk());
        call(json(post(ROUTES), Map.of("resource", Map.of("name", "EP_SPLIT2", "uri", "/api/v1/split2", "status", 1))), updater)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("'Route 등록' 권한이 없습니다")));

        // Upstream · Service 는 등록·수정이 한 권한 — create 와 write 가 같이 온다
        Authentication svcWriter = userWith("svc.writer", dev(PermissionCode.SERVICE_WRITE));
        call(get(SVC), svcWriter).andExpect(jsonPath("$.permissions.create").value(true))
                .andExpect(jsonPath("$.permissions.write").value(true));
    }

    @Test
    @DisplayName("Service 목록에 labels.path_prefix 가 온다 (새 Route with Spec 의 경로 접두사 기본값)")
    void servicePathPrefix() throws Exception {
        call(get(SVC), userWith("svc.viewer")).andExpect(jsonPath("$.items[?(@.id=='erp-svc')].pathPrefix").value("/api/v1/erp"))
                .andExpect(jsonPath("$.items[?(@.id=='mes-svc')].pathPrefix").value(""));
    }

    @Test
    @DisplayName("목록은 권한 없이 누구나 — 원본(tls 키 등)은 없다. 상세는 상세조회 권한(환경별)")
    void listOpenDetailGuarded() throws Exception {
        Authentication nobody = userWith("nobody");
        String ups = call(get(UP), nobody).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(8))
                .andExpect(jsonPath("$.items[0].nodeLabel").value("10.20.3.11:8080 외 1"))
                .andExpect(jsonPath("$.permissions.view").value(false))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(ups).doesNotContain("must-not-leak", "client_key");
        call(get(SVC), nobody).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(10))
                .andExpect(jsonPath("$.items[0].logKey").value("erp"));
        call(get(UP + "/erp-up"), nobody).andExpect(status().isForbidden());
        call(get(SVC + "/erp-svc"), nobody).andExpect(status().isForbidden());

        Authentication viewer = userWith("viewer", dev(PermissionCode.UPSTREAM_VIEW));
        JsonNode d = body(call(get(UP + "/hr-up"), viewer).andExpect(status().isOk()));
        assertThat(d.at("/raw/tls/client_key").asText()).isEqualTo("MOCK-TLS-KEY-must-not-leak");
        assertThat(d.at("/permissions/write").asBoolean()).isFalse();
        call(get("/api/gateways/prod/upstreams/erp-up"), viewer).andExpect(status().isForbidden());
        call(get(SVC + "/erp-svc"), viewer).andExpect(status().isForbidden());
        call(get(UP + "/nope"), viewer).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("등록: id 가 없으면 게이트웨이가 정하고(POST), 있으면 그 id 로(PUT). 같은 id 는 409. 검증 실패는 400")
    void create() throws Exception {
        Authentication writer = userWith("writer", dev(PermissionCode.UPSTREAM_WRITE), dev(PermissionCode.SERVICE_WRITE));
        Map<String, Object> node = Map.of("host", "10.1.1.1", "port", 8080, "weight", 1);

        JsonNode auto = body(call(json(post(UP), Map.of("resource", Map.of("name", "자동", "nodes", List.of(node)))), writer)
                .andExpect(status().isCreated()));
        assertThat(auto.get("id").asText()).matches("\\d+");
        assertThat(auto.at("/raw/name").asText()).isEqualTo("자동");

        call(json(post(UP), Map.of("resource", Map.of("id", "new-up", "nodes", List.of(node)))), writer)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value("new-up"));
        call(json(post(UP), Map.of("resource", Map.of("id", "erp-up", "nodes", List.of(node)))), writer)
                .andExpect(status().isConflict());
        JsonNode err = body(call(json(post(UP), Map.of("resource", Map.of("name", "노드없음"))), writer)
                .andExpect(status().isBadRequest()));
        assertThat(err.get("details").toString()).contains("필수 키 누락: nodes");

        call(json(post(SVC), Map.of("resource", Map.of("id", "new-svc", "name", "신규", "upstream_id", "new-up"))), writer)
                .andExpect(status().isCreated());
        call(get(SVC), writer).andExpect(jsonPath("$.total").value(11));
        call(get(UP), writer).andExpect(jsonPath("$.total").value(10));
    }

    @Test
    @DisplayName("수정: 등록·수정 권한, 서버 필드는 빼고 PUT, id 변경 금지, 동시 수정 409, 이력")
    void update() throws Exception {
        Authentication viewer = userWith("viewer2", dev(PermissionCode.SERVICE_VIEW));
        Authentication writer = userWith("writer2", dev(PermissionCode.SERVICE_VIEW), dev(PermissionCode.SERVICE_WRITE));
        ObjectNode raw = (ObjectNode) body(call(get(SVC + "/erp-svc"), writer)).get("raw");
        long base = raw.get("update_time").asLong();
        raw.put("desc", "ERP 수정");
        ((ObjectNode) raw.get("labels")).put("name_prefix", "EP_ERP2_");

        call(json(put(SVC + "/erp-svc"), Map.of("resource", raw, "baseUpdateTime", base)), viewer).andExpect(status().isForbidden());
        JsonNode saved = body(call(json(put(SVC + "/erp-svc"), Map.of("resource", raw, "baseUpdateTime", base)), writer)
                .andExpect(status().isOk()));
        assertThat(saved.at("/raw/desc").asText()).isEqualTo("ERP 수정");
        assertThat(saved.at("/raw/id").asText()).isEqualTo("erp-svc");
        call(get(SVC), writer).andExpect(jsonPath("$.items[0].namePrefix").value("EP_ERP2_"));

        call(json(put(SVC + "/erp-svc"), Map.of("resource", raw, "baseUpdateTime", base)), writer)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("MODIFIED"));
        ObjectNode renamed = raw.deepCopy();
        renamed.put("id", "other");
        call(json(put(SVC + "/erp-svc"), Map.of("resource", renamed)), writer).andExpect(status().isBadRequest());

        assertThat(audit.recent(5)).anySatisfy(a -> {
            assertThat(a.action()).isEqualTo("SERVICE_UPDATE");
            assertThat(a.target()).isEqualTo("service:dev/erp-svc");
            assertThat(a.detail()).contains("desc", "labels.name_prefix");
        });
    }

    @Test
    @DisplayName("삭제: 삭제 권한 필요. 다른 리소스가 쓰고 있으면 게이트웨이 거절 사유를 400 으로 보여 준다")
    void deleteResource() throws Exception {
        Authentication writer = userWith("writer3", dev(PermissionCode.UPSTREAM_VIEW), dev(PermissionCode.UPSTREAM_WRITE));
        Authentication deleter = userWith("deleter", dev(PermissionCode.UPSTREAM_DELETE), dev(PermissionCode.SERVICE_DELETE));
        call(delete(UP + "/unused-up"), writer).andExpect(status().isForbidden());
        call(delete(UP + "/erp-up"), deleter).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("GATEWAY_REJECTED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("is still using it")));
        // unused-up 은 unused-svc 가 쓰고 있다 — Service 를 먼저 지우면 지울 수 있다
        call(delete(UP + "/unused-up"), deleter).andExpect(status().isBadRequest());
        call(delete(SVC + "/unused-svc"), deleter).andExpect(status().isNoContent());
        call(delete(UP + "/unused-up"), deleter).andExpect(status().isNoContent());
        call(get(UP), deleter).andExpect(jsonPath("$.total").value(7));
    }

    @Test
    @DisplayName("Route: 목록은 누구나(+권한), 상세는 상세조회, 수정으로 shi-auth 제거(전체 허용), 자동 id 등록, 삭제")
    void routes() throws Exception {
        Authentication nobody = userWith("route.nobody");
        call(get(ROUTES), nobody).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(16))
                .andExpect(jsonPath("$.permissions.view").value(false));
        call(get(ROUTES + "/1001"), nobody).andExpect(status().isForbidden());

        Authentication editor = userWith("route.editor", dev(PermissionCode.ROUTE_VIEW), dev(PermissionCode.ROUTE_CREATE),
                dev(PermissionCode.ROUTE_WRITE), dev(PermissionCode.ROUTE_DELETE));
        ObjectNode raw = (ObjectNode) body(call(get(ROUTES + "/1001"), editor).andExpect(status().isOk())).get("raw");
        assertThat(raw.at("/plugins/shi-auth/allowed_groups/0").asText()).isEqualTo("ERP");
        ((ObjectNode) raw.get("plugins")).remove("shi-auth");
        raw.put("status", 0);
        JsonNode saved = body(call(json(put(ROUTES + "/1001"), Map.of("resource", raw,
                "baseUpdateTime", raw.get("update_time").asLong())), editor).andExpect(status().isOk()));
        assertThat(saved.at("/raw/plugins/shi-auth").isMissingNode()).isTrue();
        call(get(ROUTES), editor).andExpect(jsonPath("$.items[0].hasAuth").value(false))
                .andExpect(jsonPath("$.items[0].status").value(0));

        ObjectNode bad = raw.deepCopy();
        bad.remove("uri");
        bad.putArray("methods").add("FETCH");
        JsonNode err = body(call(json(put(ROUTES + "/1001"), Map.of("resource", bad)), editor).andExpect(status().isBadRequest()));
        assertThat(err.get("details").toString()).contains("필수 키 누락: uri (또는 uris)", "methods 에 알 수 없는 값이 있습니다: FETCH");

        JsonNode created = body(call(json(post(ROUTES), Map.of("resource", Map.of("name", "EP_NEW", "uri", "/api/v1/new",
                "service_id", "erp-svc", "status", 1))), editor).andExpect(status().isCreated()));
        String id = created.get("id").asText();
        call(get(ROUTES), editor).andExpect(jsonPath("$.total").value(17));
        call(delete(ROUTES + "/" + id), editor).andExpect(status().isNoContent());
        call(delete(ROUTES + "/1002"), nobody).andExpect(status().isForbidden());
        assertThat(audit.recent(5)).anySatisfy(a -> assertThat(a.action()).isEqualTo("ROUTE_UPDATE"));
    }

    @Test
    @DisplayName("헬스 상태(Control API): 전체 목록은 누구나, 하나는 상세조회 권한. 체커가 없으면 사유")
    void health() throws Exception {
        Authentication nobody = userWith("nobody2");
        JsonNode all = body(call(get(UP + "/health"), nobody).andExpect(status().isOk()));
        assertThat(all.get("checkers")).hasSize(2);
        assertThat(all.at("/checkers/0/srcId").asText()).isEqualTo("erp-up");
        assertThat(all.at("/checkers/0/nodes/0/status").asText()).isEqualTo("healthy");

        call(get(UP + "/erp-up/health"), nobody).andExpect(status().isForbidden());
        Authentication viewer = userWith("viewer3", dev(PermissionCode.UPSTREAM_VIEW));
        call(get(UP + "/mes-up/health"), viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.checker.nodes[1].status").value("unhealthy"));
        call(get(UP + "/plm-up/health"), viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.checker").doesNotExist())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("헬스체커가 아직 없습니다")));
    }
}
