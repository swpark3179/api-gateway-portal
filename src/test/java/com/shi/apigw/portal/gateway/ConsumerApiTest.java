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

/**
 * Consumer 상세·저장·삭제·토큰 API — 권한 세분화(환경별)와 검증, mock 게이트웨이에 실제로 반영되는지.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Transactional
class ConsumerApiTest {

    static final String DEV = "/api/gateways/dev/consumers";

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

    /** 일반 사용자를 만들고 주어진 개인 권한을 준다 */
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
    @DisplayName("목록은 누구나, 상세는 상세조회 권한 — 개발에 준 권한은 운영에 통하지 않는다")
    void viewPermissionPerEnv() throws Exception {
        Authentication nobody = userWith("no.perm");
        call(get(DEV), nobody).andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions.view").value(false))
                .andExpect(jsonPath("$.permissions.write").value(false));
        call(get(DEV + "/erp_order_client"), nobody).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));

        Authentication viewer = userWith("viewer", dev(PermissionCode.CONSUMER_VIEW));
        call(get(DEV), viewer).andExpect(jsonPath("$.permissions.view").value(true));
        JsonNode d = body(call(get(DEV + "/erp_order_client"), viewer).andExpect(status().isOk()));
        assertThat(d.at("/raw/plugins/jwt-auth/secret").asText()).isEqualTo("MOCK-SECRET-must-not-leak-01");
        assertThat(d.at("/raw/id").asText()).isEqualTo("erp_order_client");
        assertThat(d.at("/permissions/write").asBoolean()).isFalse();
        call(get("/api/gateways/prod/consumers/erp_order_client"), viewer).andExpect(status().isForbidden());

        // 토큰 조회도 상세조회 권한
        JsonNode t = body(call(get(DEV + "/erp_order_client/token"), viewer).andExpect(status().isOk()));
        assertThat(t.get("token").asText())
                .isEqualTo(JwtTokens.sign("erp-order", "MOCK-SECRET-must-not-leak-01").token());
        call(get(DEV + "/erp_order_client/token"), nobody).andExpect(status().isForbidden());
        call(get(DEV + "/no_such"), viewer).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("수정: 등록·수정 권한 필요, 필수 키 검증, 서버 필드(id·시간)는 빼고 저장, 동시 수정은 409")
    void update() throws Exception {
        Authentication viewer = userWith("viewer2", dev(PermissionCode.CONSUMER_VIEW));
        Authentication writer = userWith("writer", dev(PermissionCode.CONSUMER_VIEW), dev(PermissionCode.CONSUMER_WRITE));
        ObjectNode raw = (ObjectNode) body(call(get(DEV + "/erp_order_client"), writer)).get("raw");
        long baseUpdate = raw.get("update_time").asLong();

        raw.put("desc", "ERP 수주 연동(수정)");
        call(json(put(DEV + "/erp_order_client"), Map.of("consumer", raw, "baseUpdateTime", baseUpdate)), viewer)
                .andExpect(status().isForbidden());

        ObjectNode missing = raw.deepCopy();
        missing.remove("id");
        ((ObjectNode) missing.at("/plugins/jwt-auth")).remove("exp");
        JsonNode err = body(call(json(put(DEV + "/erp_order_client"), Map.of("consumer", missing)), writer)
                .andExpect(status().isBadRequest()));
        assertThat(err.get("error").asText()).isEqualTo("VALIDATION");
        assertThat(err.get("details").toString()).contains("필수 키 누락: id", "필수 키 누락: plugins.jwt-auth.exp");

        // id·create_time·update_time 이 본문에 있어도 포털이 빼고 보낸다 (mock 게이트웨이는 그대로 오면 400)
        JsonNode saved = body(call(json(put(DEV + "/erp_order_client"),
                Map.of("consumer", raw, "baseUpdateTime", baseUpdate)), writer).andExpect(status().isOk()));
        assertThat(saved.at("/raw/desc").asText()).isEqualTo("ERP 수주 연동(수정)");
        assertThat(saved.at("/raw/create_time").asLong()).isEqualTo(raw.get("create_time").asLong());
        assertThat(saved.at("/raw/update_time").asLong()).isNotEqualTo(baseUpdate);

        // 목록 캐시도 갱신된다
        call(get(DEV), writer).andExpect(jsonPath("$.items[0].desc").value("ERP 수주 연동(수정)"));

        // 옛 update_time 으로 다시 저장하면 409
        call(json(put(DEV + "/erp_order_client"), Map.of("consumer", raw, "baseUpdateTime", baseUpdate)), writer)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("MODIFIED"));
        // username 은 바꿀 수 없다
        ObjectNode renamed = raw.deepCopy();
        renamed.put("username", "other_name");
        call(json(put(DEV + "/erp_order_client"), Map.of("consumer", renamed)), writer)
                .andExpect(status().isBadRequest());

        assertThat(audit.recent(5)).anySatisfy(a -> {
            assertThat(a.action()).isEqualTo("CONSUMER_UPDATE");
            assertThat(a.target()).isEqualTo("consumer:dev/erp_order_client");
            assertThat(a.detail()).isEqualTo("변경: desc").doesNotContain("MOCK-SECRET");
        });
    }

    @Test
    @DisplayName("등록: 이미 있는 username 은 409, 새 username 은 201 후 목록에 나온다")
    void create() throws Exception {
        Authentication writer = userWith("creator", dev(PermissionCode.CONSUMER_WRITE));
        Map<String, Object> consumer = Map.of("id", "new_client", "username", "new_client", "desc", "신규",
                "plugins", Map.of("jwt-auth", Map.of("key", "new-key", "secret", "s3cret", "exp", 86400,
                        "auth_groups", List.of("ERP"))));
        call(json(post(DEV), Map.of("consumer", Map.of("id", "erp_order_client", "username", "erp_order_client",
                "desc", "", "plugins", Map.of("jwt-auth", Map.of("key", "k", "secret", "s", "exp", 1))))), writer)
                .andExpect(status().isConflict());

        call(json(post(DEV), Map.of("consumer", consumer)), writer).andExpect(status().isCreated())
                .andExpect(jsonPath("$.raw.username").value("new_client"))
                .andExpect(jsonPath("$.raw.id").value("new_client"));
        call(get(DEV), writer).andExpect(jsonPath("$.total").value(13));
    }

    @Test
    @DisplayName("삭제: 삭제 권한 필요, 삭제 후 상세는 404")
    void deleteConsumer() throws Exception {
        Authentication writer = userWith("writer3", dev(PermissionCode.CONSUMER_VIEW), dev(PermissionCode.CONSUMER_WRITE));
        Authentication deleter = userWith("deleter", dev(PermissionCode.CONSUMER_VIEW), dev(PermissionCode.CONSUMER_DELETE));
        call(delete(DEV + "/dw_extract"), writer).andExpect(status().isForbidden());
        call(delete(DEV + "/dw_extract"), deleter).andExpect(status().isNoContent());
        call(get(DEV + "/dw_extract"), deleter).andExpect(status().isNotFound());
        call(get(DEV), deleter).andExpect(jsonPath("$.total").value(11));
    }

    @Test
    @DisplayName("토큰 재발급: 재발급 권한 필요, secret 이 바뀌고 새 토큰은 기존 토큰과 다르다")
    void reissue() throws Exception {
        Authentication viewer = userWith("viewer4", dev(PermissionCode.CONSUMER_VIEW));
        Authentication tokenAdmin = userWith("token.admin", dev(PermissionCode.CONSUMER_VIEW), dev(PermissionCode.CONSUMER_TOKEN));
        String before = body(call(get(DEV + "/mes_line_monitor/token"), viewer)).get("token").asText();

        call(json(post(DEV + "/mes_line_monitor/token"), Map.of()), viewer).andExpect(status().isForbidden());
        JsonNode r = body(call(json(post(DEV + "/mes_line_monitor/token"), Map.of()), tokenAdmin)
                .andExpect(status().isOk()));
        String newSecret = r.at("/detail/raw/plugins/jwt-auth/secret").asText();
        assertThat(newSecret).matches("[0-9a-f]{32}");
        assertThat(r.at("/token/token").asText()).isNotEqualTo(before)
                .isEqualTo(JwtTokens.sign("mes-line", newSecret).token());
        // 다른 플러그인은 그대로
        assertThat(r.at("/detail/raw/plugins/shi-personal-auth/secret").asText())
                .isEqualTo("MOCK-PERSONAL-SECRET-must-not-leak");
        assertThat(body(call(get(DEV + "/mes_line_monitor/token"), viewer)).get("token").asText())
                .isEqualTo(r.at("/token/token").asText());
        assertThat(audit.recent(5)).anySatisfy(a -> assertThat(a.action()).isEqualTo("CONSUMER_TOKEN_REISSUE"));

        // jwt-auth 가 없는 Consumer 는 재발급 불가
        Authentication admin = UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(1L, "mock.user", null, null, null, true, Instant.now()), null,
                List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_ADMIN)));
        call(json(post(DEV + "/legacy_batch/token"), Map.of()), admin).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NO_CREDENTIAL"));
    }

    @Test
    @DisplayName("관리자는 모든 Consumer 권한을 가진다. 변경 요청은 CSRF 토큰이 없으면 403")
    void adminAndCsrf() throws Exception {
        Authentication admin = UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(1L, "mock.user", null, null, null, true, Instant.now()), null,
                List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_ADMIN)));
        call(get("/api/gateways/prod/consumers"), admin)
                .andExpect(jsonPath("$.permissions.view").value(true))
                .andExpect(jsonPath("$.permissions.token").value(true));
        mvc.perform(delete(DEV + "/dw_extract").with(authentication(admin))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("CSRF"));
    }
}
