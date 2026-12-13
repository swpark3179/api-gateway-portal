package com.shi.apigw.portal.faq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.access.PortalUser;
import com.shi.apigw.portal.access.UserAccountService;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.auth.SecurityConfig;
import com.shi.apigw.portal.sso.SsoUser;
import java.nio.charset.StandardCharsets;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** AI FAQ — 본인이 받은 답변만 등록, 질문자 정보 가림, 작성자 미저장(이력에만), 목록은 누구나, 수정·삭제는 관리자 */
@SpringBootTest
// SSE 는 다른 스레드가 응답을 쓰므로, 결과를 출력용으로 훑는 MockMvc 핸들러와 경합한다(ConcurrentModificationException) — 출력을 끈다
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@ActiveProfiles("mock")
@Transactional
class FaqApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    UserAccountService users;
    @Autowired
    AuditService audit;

    Authentication login(String loginId, String name, String epid, String email, boolean admin) {
        PortalUser u = users.recordLogin(new SsoUser(Map.of(SsoUser.EP_LOGINID, loginId, SsoUser.EP_USERID, epid,
                SsoUser.EP_USERNAME, name, SsoUser.EP_MAIL, email, SsoUser.EP_SABUN, "12345678"), Instant.now()));
        List<SimpleGrantedAuthority> roles = admin
                ? List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER), new SimpleGrantedAuthority(SecurityConfig.ROLE_ADMIN))
                : List.of(new SimpleGrantedAuthority(SecurityConfig.ROLE_USER));
        return UsernamePasswordAuthenticationToken.authenticated(
                new PortalPrincipal(u.getId(), loginId, name, null, email, admin, Instant.now(), epid), null, roles);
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

    /** AI 에 물어 done 의 messageId 를 받는다 */
    String ask(Authentication who, List<Map<String, String>> messages) throws Exception {
        MvcResult r = mvc.perform(post("/api/ai/chat").with(authentication(who)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("messages", messages))))
                .andExpect(request().asyncStarted()).andReturn();
        r.getAsyncResult(15_000);
        String sse = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String event = "";
        for (String line : sse.split("\\R")) {
            if (line.startsWith("event:")) {
                event = line.substring(6).trim();
            } else if (line.startsWith("data:") && event.equals("done")) {
                return mapper.readTree(line.substring(5)).path("messageId").asText();
            }
        }
        throw new AssertionError("done 이벤트가 없습니다: " + sse);
    }

    @Test
    @DisplayName("등록: 질문자 이름 · Knox ID · EPID · 메일 · 전화번호를 가리고, FAQ 에는 작성자가 없고, 관리자 이력에만 남는다")
    void createMasked() throws Exception {
        Authentication asker = login("faq.user", "홍테스트", "D000000000000FAQ0001", "faq.user@samsung.com", false);
        String q = "홍테스트(faq.user, D000000000000FAQ0001)입니다. 연락처 010-1234-5678 / faq.user@samsung.com. 권한그룹은 어떻게 동작해?";
        String id = ask(asker, List.of(Map.of("role", "user", "content", "처음 질문"), Map.of("role", "assistant", "content", "처음 답"),
                Map.of("role", "user", "content", q)));

        JsonNode faq = body(call(post("/api/faq"), asker, Map.of("messageId", id, "category", "Route")).andExpect(status().isCreated()));
        String all = faq.toString();
        assertThat(all).doesNotContain("홍테스트", "faq.user", "D000000000000FAQ0001", "010-1234-5678", "samsung.com");
        assertThat(all).contains("[질문자]", "[전화번호]");
        assertThat(faq.path("turns")).hasSize(2); // 마지막 질문 + 답변만 (이전 대화 제외)
        assertThat(faq.path("turns").get(1).path("content").asText()).contains("mock 응답");
        assertThat(faq.path("category").asText()).isEqualTo("Route");
        assertThat(faq.path("title").asText()).startsWith("[질문자]");
        assertThat(faq.has("author") || faq.has("createdBy")).isFalse();
        assertThat(audit.recent(5)).anyMatch(a -> a.action().equals("FAQ_CREATE") && a.actor().equals("faq.user"));

        String id2 = ask(asker, List.of(Map.of("role", "user", "content", "처음 질문"), Map.of("role", "assistant", "content", "처음 답"),
                Map.of("role", "user", "content", "두 번째")));
        JsonNode withHistory = body(call(post("/api/faq"), asker,
                Map.of("messageId", id2, "title", "대화 전체", "category", "없는분류", "includeHistory", true)));
        assertThat(withHistory.path("turns")).hasSize(4);
        assertThat(withHistory.path("category").asText()).isEqualTo("기타");
    }

    @Test
    @DisplayName("남이 받은 답변이나 모르는 messageId 는 등록할 수 없다 (화면이 보낸 글로 FAQ 를 만들 수 없다)")
    void onlyOwnAnswers() throws Exception {
        Authentication a = login("faq.a", "가사용", "D00000000000000FAQA1", "a@x.com", false);
        Authentication b = login("faq.b", "나사용", "D00000000000000FAQB1", "b@x.com", false);
        String id = ask(a, List.of(Map.of("role", "user", "content", "질문")));
        call(post("/api/faq"), b, Map.of("messageId", id)).andExpect(status().isNotFound());
        call(post("/api/faq"), a, Map.of("messageId", "forged-id")).andExpect(status().isNotFound());
        call(post("/api/faq"), a, Map.of("messageId", id)).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("목록 · 상세는 누구나, 제목 · 분류 수정과 삭제는 설정 관리자만 (이력 FAQ_UPDATE · FAQ_DELETE)")
    void adminOnlyEdit() throws Exception {
        Authentication user = login("faq.reader", "읽는이", "D0000000000000READ01", "r@x.com", false);
        Authentication admin = login("faq.admin", "관리자", "D000000000000ADMIN01", "ad@x.com", true);
        String id = ask(user, List.of(Map.of("role", "user", "content", "Upstream 헬스체크 설정")));
        long faqId = body(call(post("/api/faq"), user, Map.of("messageId", id, "category", "Upstream"))).path("id").asLong();

        JsonNode list = body(call(get("/api/faq?category=Upstream"), user, null).andExpect(status().isOk()));
        assertThat(list.path("items").toString()).contains("Upstream 헬스체크 설정");
        assertThat(list.path("categories").toString()).contains("권한");
        call(get("/api/faq?q=헬스체크"), user, null).andExpect(status().isOk());
        call(get("/api/faq/" + faqId), user, null).andExpect(status().isOk());

        call(put("/api/faq/" + faqId), user, Map.of("title", "x")).andExpect(status().isForbidden());
        call(delete("/api/faq/" + faqId), user, null).andExpect(status().isForbidden());

        JsonNode edited = body(call(put("/api/faq/" + faqId), admin, Map.of("title", "헬스체크 설정 방법", "category", "배포"))
                .andExpect(status().isOk()));
        assertThat(edited.path("title").asText()).isEqualTo("헬스체크 설정 방법");
        assertThat(edited.path("category").asText()).isEqualTo("배포");
        call(delete("/api/faq/" + faqId), admin, null).andExpect(status().isNoContent());
        call(get("/api/faq/" + faqId), user, null).andExpect(status().isNotFound());
        assertThat(audit.recent(5)).anyMatch(a -> a.action().equals("FAQ_DELETE") && a.actor().equals("faq.admin"));
    }
}
