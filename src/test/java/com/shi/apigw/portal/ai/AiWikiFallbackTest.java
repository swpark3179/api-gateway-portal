package com.shi.apigw.portal.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.wiki.WikiService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** llm-wiki 검색이 실패해도 AI 답변은 원래대로 — 위키 때문에 질문이 막히면 안 된다 */
@SpringBootTest
@ActiveProfiles("mock")
class AiWikiFallbackTest {

    @Autowired
    AiService aiService;
    @MockitoSpyBean
    WikiService wiki;

    @Test
    @DisplayName("위키 검색이 예외를 던지면 참고 절 없이 그대로 준비한다")
    void wikiFailureDoesNotBlock() {
        doThrow(new IllegalStateException("색인 오류")).when(wiki).contextFor(anyString(), anyInt(), anyInt(), anyDouble());
        PortalPrincipal admin = new PortalPrincipal(1L, "mock.admin", null, null, null, true, Instant.now());
        AiService.Prepared p = aiService.prepare(admin, new AiService.ChatBody(
                List.of(new AiService.Message("user", "토큰 재발급은 어떻게 하나요?")), "default", null));
        assertThat(p.request().systemPrompt()).contains("[현재 등록 정보]").doesNotContain("[llm-wiki 참고 지식]");
        assertThat(p.wikiPages()).isEmpty();
    }
}
