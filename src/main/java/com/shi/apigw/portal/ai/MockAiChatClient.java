package com.shi.apigw.portal.ai;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * mock 프로필용 가짜 AI — FabriX 키 없이 화면 흐름(스트리밍 · 조회 · 제안 · 차단 · 답변 양식)을 확인한다.
 *
 * <pre>
 *   질문에 "오류"          → 실패
 *   질문에 "삭제 API"      → curl -X DELETE … 를 답한다 (포털이 차단해야 한다)
 *   질문에 "조회"          → 개발 Route 1301 · 운영 Route 1001 조회 요청 → 다음 라운드에서 결과로 답
 *   질문에 "권한그룹 추가" → 개발 Route 1301 수정 제안 (allowed_groups 에 ERP 추가)
 *   질문에 "등록"          → 개발 Route 신규 등록 제안
 *   그 밖                 → 답변 양식 견본 (표 · 코드 · 강조 상자 · 배지 · 점검표)
 * </pre>
 */
@Component
@ConditionalOnProperty(name = "portal.ai.mock", havingValue = "true")
public class MockAiChatClient implements AiChatClient {

    @Override
    public String stream(ChatRequest request, Listener listener) {
        List<String> contents = request.contents();
        String last = contents.get(contents.size() - 1);
        String question = last.startsWith("[포털 조회 결과]") && contents.size() >= 3 ? contents.get(contents.size() - 3) : last;
        if (question.contains("오류")) {
            throw new AiException("ERROR", "(mock) AI 호출 실패를 흉내 냈습니다.");
        }
        String system = request.systemPrompt() == null ? "" : request.systemPrompt();
        String answer;
        if (last.startsWith("[포털 조회 결과]")) {
            answer = lookupAnswer(last);
        } else if (question.contains("삭제 API")) {
            answer = "Route 를 지우려면 Admin API 를 이렇게 부릅니다.\n\n```bash\ncurl -X DELETE \\\n"
                    + "  http://apisix-dev:9180/apisix/admin/routes/1001 \\\n  -H 'X-API-KEY: …'\n```\n";
        } else if (question.contains("조회")) {
            answer = "**(mock 응답)** 상세 설정을 확인해 보겠습니다.\n\n"
                    + "```portal-action\n{\"action\":\"view\",\"kind\":\"route\",\"env\":\"dev\",\"id\":\"1301\"}\n```\n"
                    + "```portal-action\n{\"action\":\"view\",\"kind\":\"route\",\"env\":\"prod\",\"id\":\"1001\"}\n```\n";
        } else if (question.contains("권한그룹 추가")) {
            answer = "**(mock 응답)** `EP_HR_EMPLOYEE`(개발 Route `1301`)는 지금 `HR` 그룹만 호출할 수 있습니다. "
                    + "`ERP` 그룹을 더하면 :ok[ERP 연동] 시스템도 호출할 수 있습니다.\n\n"
                    + "| 항목 | 지금 | 바꾼 뒤 |\n|---|---|---|\n| allowed_groups | `HR` | `HR`, `ERP` |\n\n"
                    + "```portal-action\n{\"action\":\"update\",\"kind\":\"route\",\"env\":\"dev\",\"id\":\"1301\","
                    + "\"patch\":{\"plugins\":{\"shi-auth\":{\"allowed_groups\":[\"HR\",\"ERP\"]}}},\"summary\":\"ERP 그룹 호출 허용\"}\n```\n"
                    + "> [!WARNING]\n> 저장하면 ERP 그룹의 모든 Consumer 가 직원 정보 API 를 부를 수 있습니다.\n";
        } else if (question.contains("등록")) {
            answer = "**(mock 응답)** 송장 조회 Route 를 새로 등록하는 제안입니다.\n\n"
                    + "```portal-action\n{\"action\":\"create\",\"kind\":\"route\",\"env\":\"dev\",\"resource\":{\"name\":\"EP_ERP_INVOICE\","
                    + "\"uri\":\"/api/v1/erp/invoices\",\"methods\":[\"GET\"],\"service_id\":\"erp-svc\",\"status\":1,"
                    + "\"plugins\":{\"shi-auth\":{\"allowed_groups\":[\"ERP\"]},\"proxy-rewrite\":{\"uri\":\"/invoices\"}}},"
                    + "\"summary\":\"송장 조회 Route\"}\n```\n";
        } else {
            answer = template(question, contents.size(), system.contains("[첨부 설정]"), system.contains("[현재 등록 정보]"));
        }
        listener.onThinking();
        pause(150);
        for (String part : answer.split("(?<=\\s)")) {
            if (listener.cancelled()) {
                return "cancelled";
            }
            listener.onDelta(part);
            pause(8);
        }
        return "stop";
    }

    private static String lookupAnswer(String results) {
        boolean denied = results.contains("권한 없음");
        return "조회 결과를 확인했습니다.\n\n"
                + "| 대상 | 결과 |\n|---|---|\n"
                + "| :dev[개발] Route `1301` | " + (results.contains("개발 Route '1301': 조회함") ? ":ok[조회함]" : ":warn[조회 못함]") + " |\n"
                + "| :prod[운영] Route `1001` | " + (results.contains("운영 Route '1001': 조회함") ? ":ok[조회함]" : ":warn[권한 필요]") + " |\n\n"
                + (denied ? "> [!NOTE]\n> 일부 설정은 권한이 없어 보지 못했습니다. 필요하면 포털 관리자에게 상세조회 권한을 요청하세요.\n" : "");
    }

    /** 답변 양식 견본 */
    private static String template(String question, int turns, boolean attached, boolean inventory) {
        return "**(mock 응답)** 실제 FabriX 를 부르지 않았습니다. 질문: " + oneLine(question) + "\n\n"
                + "### 요약\n"
                + "- 대화 길이: " + turns + "개 메시지\n"
                + "- 첨부 설정: " + (attached ? "있음 (비밀값은 `***` 로 가려 보냈습니다)" : "없음") + "\n"
                + "- 등록 정보 참고: " + (inventory ? ":ok[포함]" : ":warn[없음]") + "\n\n"
                + "#### Route 권한 상태\n"
                + "| Route | 권한 | 상태 |\n|---|---|---|\n"
                + "| `EP_ERP_ORDER_LIST` | `ERP`, `ORDER` | :ok[활성] |\n"
                + "| `EP_PUBLIC_NOTICE` | 전체 허용 | :warn[권한 검사 없음] |\n"
                + "| `EP_QA_INSPECTION` | 허용 그룹 없음 | :err[호출 불가] |\n\n"
                + "```json\n{\n  \"plugins\": { \"shi-auth\": { \"allowed_groups\": [\"EXAMPLE\"] } },\n  \"status\": 1,\n  \"enable\": true\n}\n```\n\n"
                + "> [!TIP]\n> 그룹을 바꾸기 전에 ==Consumer 의 권한그룹==과 겹치는지 먼저 보세요.\n\n"
                + "- [x] Consumer 권한그룹 확인\n- [ ] Route allowed_groups 수정\n\n"
                + "-# 실제 환경에서는 `portal.ai.*` 에 FabriX 키를 넣으면 이 자리에 모델 답변이 나옵니다.\n";
    }

    private static String oneLine(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
