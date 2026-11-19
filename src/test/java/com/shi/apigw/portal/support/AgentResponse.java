package com.shi.apigw.portal.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Agent 응답 파싱 (테스트용). 바깥 JSON → data(문자열 JSON) → 안쪽 JSON 2단계.
 *
 * @param rpcode   RETURN_SUCCESS / ERROR
 * @param detail   rpcode=ERROR 일 때 사유 (HAVE_NO_DATA, NONE_ERROR, ERR_JSON_PARSING ...)
 * @param data     안쪽 JSON (rpcode=RETURN_SUCCESS 일 때) — result, key, userInfo, errorCode, errorMsg
 */
public record AgentResponse(String rpcode, String detail, JsonNode data) {

    public static AgentResponse parse(ObjectMapper mapper, String raw) throws Exception {
        JsonNode outer = mapper.readTree(raw);
        JsonNode dataNode = outer.get("data");
        JsonNode data = null;
        if (dataNode != null && dataNode.isTextual()) {
            data = mapper.readTree(dataNode.asText());
        } else if (dataNode != null && dataNode.isObject()) {
            data = dataNode;
        }
        return new AgentResponse(text(outer, "rpcode"), text(outer, "detail"), data);
    }

    public String result() {
        return text(data, "result");
    }

    public String key() {
        return text(data, "key");
    }

    public String userInfo() {
        return text(data, "userInfo");
    }

    public String errorCode() {
        return text(data, "errorCode");
    }

    public String errorMsg() {
        return text(data, "errorMsg");
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
