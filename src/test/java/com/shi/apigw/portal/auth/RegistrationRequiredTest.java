package com.shi.apigw.portal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.access.AccessViews.UserRow;
import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.PortalUserRepository;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.sso.SsoUser;
import com.shi.apigw.portal.sso.mock.MockKnoxCrypto;
import java.security.KeyPair;
import java.time.Instant;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** portal.require-registration=true: 사용자 목록에 있는 사람(과 설정 관리자)만 Knox SSO 로 로그인할 수 있다 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mock")
@TestPropertySource(properties = {"portal.require-registration=true",
        "portal.admins[0]=mock.user", "portal.admins[1]=d000000000000epidadm"})
@Transactional
class RegistrationRequiredTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    KeyPair mockKnoxKeyPair;
    @Autowired
    UserAccountService users;
    @Autowired
    PortalUserRepository userRepository;

    /** 브라우저가 Knox Agent 에서 받아 오는 암호문을 직접 만들어 로그인한다 */
    ResultActions login(String epid, String loginId) throws Exception {
        String userInfo = mapper.writeValueAsString(Map.of(SsoUser.EP_USERID, epid, SsoUser.EP_LOGINID, loginId,
                SsoUser.EP_SABUN, "123", SsoUser.EP_USERNAME, "테스트"));
        MockKnoxCrypto.EncryptedPayload p = MockKnoxCrypto.encrypt(mockKnoxKeyPair.getPublic(), userInfo, 32);
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("key", p.key(), "userInfo", p.userInfo()))));
    }

    @Test
    @DisplayName("목록에 없는 계정은 403 NOT_REGISTERED (안내 문구), 사용자 행도 만들지 않는다")
    void unregisteredRejected() throws Exception {
        login("D0000000000OUTSIDER1", "outsider").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("NOT_REGISTERED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("D0000000000OUTSIDER1")));
        assertThat(userRepository.findByLoginId("outsider")).isEmpty();
        assertThat(userRepository.findByEpid("D0000000000OUTSIDER1")).isEmpty();
    }

    @Test
    @DisplayName("관리자가 EPID 로 미리 등록하면 로그인되고 Knox 정보가 채워진다. 설정 관리자는 등록 없이 로그인")
    void registeredAndAdminAllowed() throws Exception {
        UserRow row = users.register("D00000000000INSIDER1", null, "mock.user");
        login("D00000000000INSIDER1", "insider").andExpect(status().isOk())
                .andExpect(jsonPath("$.loginId").value("insider"))
                .andExpect(jsonPath("$.epid").value("D00000000000INSIDER1"));
        assertThat(userRepository.findById(row.id())).get().extracting(PortalUser::getName).isEqualTo("테스트");
        // Knox ID 가 같아도 EPID 가 다르면 (메일 도메인만 다른 사람) 막힌다
        login("D00000000000INSIDER2", "insider").andExpect(status().isForbidden());

        login("M000000000000MOCK001", "mock.user").andExpect(status().isOk()).andExpect(jsonPath("$.admin").value(true));
    }

    @Test
    @DisplayName("portal.admins 에 EPID 로 적은 관리자도 등록 없이 로그인한다 (대소문자 무시)")
    void adminByEpid() throws Exception {
        login("D000000000000EPIDADM", "epid.admin").andExpect(status().isOk())
                .andExpect(jsonPath("$.admin").value(true));
    }

    @Test
    @DisplayName("사용자를 삭제하면 다음 로그인부터 막힌다. 자기 자신은 지울 수 없다")
    void deletedUserRejected() throws Exception {
        UserRow row = users.register("D000000000000LEAVER1", null, "mock.user");
        login("D000000000000LEAVER1", "leaver").andExpect(status().isOk());

        PortalUser admin = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, "mock.user"), Instant.now()));
        Authentication adminAuth = UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(admin.getId(), "mock.user", null, null, null, true, Instant.now()), null,
                List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER), new SimpleGrantedAuthority(SecurityConfig.ROLE_ADMIN)));
        mvc.perform(delete("/api/admin/users/" + row.id()).with(authentication(adminAuth)).with(csrf()))
                .andExpect(status().isNoContent());
        login("D000000000000LEAVER1", "leaver").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("NOT_REGISTERED"));

        mvc.perform(delete("/api/admin/users/" + admin.getId()).with(authentication(adminAuth)).with(csrf()))
                .andExpect(status().isBadRequest());
    }
}
