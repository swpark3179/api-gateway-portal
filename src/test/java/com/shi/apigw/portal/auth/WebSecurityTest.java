package com.shi.apigw.portal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.sso.SsoUser;
import java.time.Instant;
import java.util.Map;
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
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@Transactional
class WebSecurityTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    UserAccountService users;

    Authentication user;
    Authentication admin;
    PortalUser normalUser;

    @BeforeEach
    void setUp() {
        normalUser = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, "kim.user", SsoUser.EP_USERNAME, "김사용"),
                Instant.now()));
        PortalUser adminUser = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, "mock.user"), Instant.now()));
        user = auth(new PortalPrincipal(normalUser.getId(), "kim.user", "김사용", null, null, false, Instant.now()),
                SecurityConfig.ROLE_USER);
        admin = auth(new PortalPrincipal(adminUser.getId(), "mock.user", "홍길동", null, null, true, Instant.now()),
                SecurityConfig.ROLE_USER, SecurityConfig.ROLE_ADMIN);
    }

    static Authentication auth(PortalPrincipal p, String... roles) {
        return UsernamePasswordAuthenticationToken.authenticated(p, null,
                java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    @DisplayName("로그인하지 않으면 API 는 401 JSON (리다이렉트 없음). SSO 설정은 공개")
    void unauthenticated() throws Exception {
        mvc.perform(get("/api/gateways/dev/consumers")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemId").value("KCC60TRAY0109"))
                .andExpect(jsonPath("$.agentUrl").value("/mock-knox-agent"));
    }

    @Test
    @DisplayName("일반 사용자도 개발/운영 Consumer 목록을 본다 — 응답에 인증 정보가 없다")
    void anyUserCanListConsumers() throws Exception {
        String dev = mvc.perform(get("/api/gateways/dev/consumers").with(authentication(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.env").value("dev"))
                .andExpect(jsonPath("$.total").value(12))
                .andExpect(jsonPath("$.items[0].username").value("erp_order_client"))
                .andExpect(jsonPath("$.items[0].groups[1]").value("ORDER"))
                .andExpect(jsonPath("$.items[0].contacts[0].name").value("김철수"))
                .andReturn().getResponse().getContentAsString();
        assertThat(dev).doesNotContain("must-not-leak", "secret", "plugins");

        mvc.perform(get("/api/gateways/prod/consumers").with(authentication(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(6))
                .andExpect(jsonPath("$.label").value("운영"));
        mvc.perform(get("/api/gateways/stage/consumers").with(authentication(user)))
                .andExpect(status().isBadRequest());
        // Route 목록도 누구나 — 플러그인 원본(헤더 토큰 등)은 응답에 없다
        String routes = mvc.perform(get("/api/gateways/dev/routes").with(authentication(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(16))
                .andExpect(jsonPath("$.items[0].name").value("EP_ERP_ORDER_LIST"))
                .andExpect(jsonPath("$.items[0].groups[0]").value("ERP"))
                .andExpect(jsonPath("$.items[11].id").value("1602"))
                .andExpect(jsonPath("$.items[11].hasAuth").value(false))
                .andExpect(jsonPath("$.items[14].internal").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(routes).doesNotContain("must-not-leak", "plugins", "upstream_id");
        mvc.perform(get("/api/gateways/dev/routes")).andExpect(status().isUnauthorized());

        mvc.perform(get("/api/gateways").with(authentication(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].env").value("dev"))
                .andExpect(jsonPath("$[1].env").value("prod"));
    }

    @Test
    @DisplayName("일반 사용자는 관리자 API 에 403, 설정 관리자는 200")
    void adminApiRequiresConfiguredAdmin() throws Exception {
        mvc.perform(get("/api/admin/users").with(authentication(user)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
        mvc.perform(post("/api/admin/groups").with(authentication(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isForbidden());

        String body = mvc.perform(get("/api/admin/users").with(authentication(admin)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        Map<String, Boolean> adminFlags = new java.util.HashMap<>();
        new com.fasterxml.jackson.databind.ObjectMapper().readTree(body)
                .forEach(n -> adminFlags.put(n.path("loginId").asText(), n.path("admin").asBoolean()));
        assertThat(adminFlags).containsEntry("mock.user", true).containsEntry("kim.user", false);
        mvc.perform(get("/api/admin/permissions").with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions[0].code").value("CONSUMER_VIEW"))
                .andExpect(jsonPath("$.permissions[0].enforced").value(true))
                .andExpect(jsonPath("$.envs[1].label").value("운영"));
    }

    @Test
    @DisplayName("변경 요청은 CSRF 토큰이 없으면 403")
    void mutationsRequireCsrf() throws Exception {
        mvc.perform(post("/api/admin/groups").with(authentication(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"운영팀\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("CSRF"));

        mvc.perform(post("/api/admin/groups").with(authentication(admin)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"운영팀\",\"description\":\"운영\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("운영팀"));
    }

    @Test
    @DisplayName("관리자가 부여한 권한을 사용자가 /api/me/permissions 로 확인한다. 잘못된 권한 코드/환경은 400")
    void grantedPermissionsAreVisibleToUser() throws Exception {
        String uid = normalUser.getId().toString();
        mvc.perform(put("/api/admin/users/" + uid + "/permissions").with(authentication(admin)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grants\":[{\"code\":\"ROUTE_VIEW\",\"env\":\"prod\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grants[0].code").value("ROUTE_VIEW"))
                .andExpect(jsonPath("$.grants[0].env").value("prod"));

        mvc.perform(get("/api/me/permissions").with(authentication(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effective.admin").value(false))
                .andExpect(jsonPath("$.effective.grants[0].code").value("ROUTE_VIEW"))
                .andExpect(jsonPath("$.effective.grants[0].sources[0].type").value("USER"));

        mvc.perform(put("/api/admin/users/" + uid + "/permissions").with(authentication(admin)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grants\":[{\"code\":\"NO_SUCH\",\"env\":\"prod\"}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/users/" + uid + "/permissions").with(authentication(admin)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grants\":[{\"code\":\"ROUTE_VIEW\",\"env\":\"stage\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("알 수 없는 환경입니다: stage"));
    }
}
