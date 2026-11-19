package com.shi.apigw.portal.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.faq.FaqSanitizer;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 삭제 구문 차단 · JSON Merge Patch · 액션 블록 읽기 · FAQ 가림 */
class AiGuardTest {

    final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("삭제 차단: curl(여러 줄 포함) · 경로 앞뒤의 DELETE · 클라이언트 delete() · fetch method · 포털 API · action delete")
    void detectsDeleteCalls() {
        assertThat(AiDeleteGuard.detect("curl -X DELETE http://apisix-dev:9180/apisix/admin/routes/1001 -H 'X-API-KEY: x'")).isTrue();
        assertThat(AiDeleteGuard.detect("curl -X DELETE \\\n  http://apisix:9180/apisix/admin/consumers/erp \\\n  -H 'X'")).isTrue();
        assertThat(AiDeleteGuard.detect("DELETE /apisix/admin/upstreams/erp-up")).isTrue();
        assertThat(AiDeleteGuard.detect("curl http://h/apisix/admin/services/svc --request DELETE")).isTrue();
        assertThat(AiDeleteGuard.detect("requests.delete(f'{base}/apisix/admin/routes/{rid}', headers=h)")).isTrue();
        assertThat(AiDeleteGuard.detect("fetch('/api/gateways/dev/routes/1001', { method: 'delete' })")).isTrue();
        assertThat(AiDeleteGuard.detect("axios.delete(`/api/gateways/prod/consumers/${name}`)")).isTrue();
        assertThat(AiDeleteGuard.detect("```portal-action\n{\"action\":\"delete\",\"kind\":\"route\",\"id\":\"1\"}\n```")).isTrue();
    }

    @Test
    @DisplayName("걸리지 않음: 조회 호출, '삭제 권한' 같은 문장, 다른 경로의 DELETE, 목록에 없는 리소스")
    void allowsOthers() {
        assertThat(AiDeleteGuard.detect("curl http://apisix:9180/apisix/admin/routes/1001 -H 'X-API-KEY: x'")).isFalse();
        assertThat(AiDeleteGuard.detect("삭제가 필요하면 Route 상세 화면에서 직접 삭제하세요 ('삭제' 권한이 필요합니다).")).isFalse();
        assertThat(AiDeleteGuard.detect("curl -X DELETE http://backend/orders/1")).isFalse();
        assertThat(AiDeleteGuard.detect("DELETE /apisix/admin/plugin_configs/1")).isFalse();
        // Route 의 methods 에 DELETE 를 넣는 설명은 삭제 호출이 아니다
        assertThat(AiDeleteGuard.detect("PUT /apisix/admin/routes/1001 로 수정합니다. methods 에 DELETE 를 넣으면 백엔드 삭제 API 도 받습니다."))
                .isFalse();
        assertThat(AiDeleteGuard.detect("Route 의 methods 에 \"DELETE\" 를 넣으세요.")).isFalse();
    }

    @Test
    @DisplayName("Merge Patch: 객체는 합치고 배열은 바꾸고 null 은 지운다. 원본은 그대로")
    void mergePatch() throws Exception {
        JsonNode target = mapper.readTree("{\"a\":1,\"plugins\":{\"shi-auth\":{\"allowed_groups\":[\"HR\"]},\"x\":{}},\"keep\":true}");
        JsonNode patch = mapper.readTree("{\"a\":2,\"plugins\":{\"shi-auth\":{\"allowed_groups\":[\"HR\",\"ERP\"]},\"x\":null}}");
        JsonNode out = JsonMergePatch.apply(target, patch);
        assertThat(out.toString()).isEqualTo("{\"a\":2,\"plugins\":{\"shi-auth\":{\"allowed_groups\":[\"HR\",\"ERP\"]}},\"keep\":true}");
        assertThat(target.path("a").asInt()).isEqualTo(1);
        List<String> paths = new java.util.ArrayList<>();
        JsonMergePatch.walk(patch, (p, v) -> paths.add(p));
        assertThat(paths).containsExactly("a", "plugins.shi-auth.allowed_groups", "plugins.x");
    }

    @Test
    @DisplayName("액션 블록: view 만 골라 같은 대상은 한 번, 최대 개수, 형식이 틀린 블록은 건너뜀")
    void viewBlocks() {
        String text = "확인합니다\n```portal-action\n{\"action\":\"view\",\"kind\":\"route\",\"env\":\"dev\",\"id\":\"1\"}\n```\n"
                + "```portal-action\n{\"action\":\"view\",\"kind\":\"routes\",\"env\":\"dev\",\"id\":\"1\"}\n```\n"
                + "```portal-action\n{\"action\":\"update\",\"kind\":\"route\",\"env\":\"dev\",\"id\":\"2\",\"patch\":{}}\n```\n"
                + "```portal-action\n{깨진 JSON\n```\n"
                + "```portal-action\n{\"action\":\"view\",\"kind\":\"consumer\",\"env\":\"prod\",\"id\":\"erp\"}\n```\n";
        List<AiActions.ViewRef> views = AiActions.views(text, mapper, new HashSet<>(), 5);
        assertThat(views).extracting(v -> v.target().key() + "/" + v.env() + "/" + v.id())
                .containsExactly("route/dev/1", "consumer/prod/erp");
        assertThat(AiActions.views(text, mapper, new HashSet<>(), 1)).hasSize(1);
    }

    @Test
    @DisplayName("FAQ 가림: 본인 이름 · Knox ID · EPID · 메일 → [질문자], 남의 메일 · 전화번호 · 주민번호 · EPID형 값도 가림")
    void sanitize() {
        String text = "홍테스트(faq.user) 입니다. EPID D000000000000FAQ0001, 메일 faq.user@samsung.com, "
                + "동료 kim@partner.co.kr / 010-1234-5678 / 02-123-4567 / 900101-1234567 / D190318051003C100036. "
                + "Route EP_ERP_ORDER_LIST 는 그대로";
        String out = FaqSanitizer.sanitize(text, List.of("홍테스트", "faq.user", "D000000000000FAQ0001", "faq.user@samsung.com"));
        assertThat(out).doesNotContain("홍테스트", "faq.user", "D000000000000FAQ0001", "kim@partner", "010-1234-5678",
                "02-123-4567", "900101-1234567", "D190318051003C100036");
        assertThat(out).contains("[질문자]", "[메일]", "[전화번호]", "[개인정보]", "[EPID]", "EP_ERP_ORDER_LIST");
    }
}
