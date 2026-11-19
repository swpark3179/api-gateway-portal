package com.shi.apigw.portal.ai;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 삭제 API 호출 구문 감지 — AI 는 Route · Consumer · Service · Upstream 을 지우지 않는다.
 * 사용자 질문(모델을 부르기 전), 모델 답변(흘러나오는 동안), 액션 요청에 모두 쓴다.
 *
 * <ul>
 *   <li>요청줄 "DELETE /apisix/admin/routes/…" (리소스 경로: /apisix/admin/… 또는 /api/gateways/{env}/…)</li>
 *   <li>리소스 경로 가까이(앞뒤)의 curl -X DELETE · --request DELETE · method: 'delete'</li>
 *   <li>requests/axios/http….delete(…routes…)</li>
 *   <li>portal-action 의 "action": "delete" · "remove" · "destroy"</li>
 * </ul>
 * 줄 끝 '\' 로 이어 쓴 여러 줄 명령도 한 줄로 붙여서 본다. "삭제 권한" 같은 문장이나 다른 경로의 DELETE 는 걸리지 않는다.
 */
public final class AiDeleteGuard {

    public static final String MESSAGE = "삭제는 AI 로 처리하지 않습니다. 답변(또는 질문)에 Route · Consumer · Service · Upstream 을 "
            + "삭제하는 API 호출이 들어 있어 차단했습니다. 삭제가 필요하면 해당 상세 화면에서 직접 삭제하세요 ('삭제' 권한이 필요합니다).";

    private static final String RESOURCE =
            "(?:/apisix/admin/|/api/gateways/[^\\s/\"'`]+/)(?:routes|consumers|services|upstreams)(?![A-Za-z_-])";
    /** curl 의 -X DELETE · --request DELETE */
    private static final String CURL_DELETE = "(?:-X|--request)[=\\s]*['\"]?DELETE(?![A-Za-z_])";
    /** fetch · axios 설정의 method: 'delete' */
    private static final String METHOD_DELETE = "(?i:method)\\s*[:=]\\s*['\"`]?(?i:delete)\\b";

    private static final List<Pattern> PATTERNS = List.of(
            // HTTP 요청줄: DELETE /apisix/admin/routes/1 · DELETE http://host/apisix/admin/routes/1
            Pattern.compile("(?:^|[\\s`'\"(])DELETE\\s+(?:https?://[^\\s/]+)?" + RESOURCE),
            Pattern.compile("(?s)" + CURL_DELETE + ".{0,200}?" + RESOURCE),
            Pattern.compile("(?s)" + RESOURCE + ".{0,200}?" + CURL_DELETE),
            Pattern.compile("(?s)" + RESOURCE + ".{0,160}?" + METHOD_DELETE),
            Pattern.compile("(?s)" + METHOD_DELETE + ".{0,160}?" + RESOURCE),
            Pattern.compile("(?is)\\b(?:requests|axios|https?|httpx|client|session|resttemplate|webclient|\\$http)\\s*\\.\\s*delete\\s*\\("
                    + ".{0,200}?(?:routes|consumers|services|upstreams)"),
            Pattern.compile("(?is)\"action\"\\s*:\\s*\"(?:delete|remove|destroy|drop)\""));

    private AiDeleteGuard() {
    }

    public static boolean detect(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String t = text.replaceAll("\\\\\\r?\\n", " ");
        for (Pattern p : PATTERNS) {
            if (p.matcher(t).find()) {
                return true;
            }
        }
        return false;
    }
}
