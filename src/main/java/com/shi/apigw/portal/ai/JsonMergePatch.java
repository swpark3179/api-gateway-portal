package com.shi.apigw.portal.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Iterator;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * JSON Merge Patch (RFC 7386) — AI 의 수정 제안 형식.
 * 객체는 키별로 합치고, null 은 그 키를 지우고, 배열·값은 통째로 바꾼다. 원본은 바꾸지 않는다.
 */
public final class JsonMergePatch {

    private JsonMergePatch() {
    }

    public static JsonNode apply(JsonNode target, JsonNode patch) {
        if (patch == null || !patch.isObject()) {
            return patch == null ? target : patch.deepCopy();
        }
        ObjectNode result = target != null && target.isObject()
                ? ((ObjectNode) target).deepCopy()
                : JsonNodeFactory.instance.objectNode();
        for (Iterator<Map.Entry<String, JsonNode>> it = patch.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (e.getValue().isNull()) {
                result.remove(e.getKey());
            } else {
                result.set(e.getKey(), apply(result.get(e.getKey()), e.getValue()));
            }
        }
        return result;
    }

    /** patch 의 모든 잎(값) 을 점 경로와 함께 돈다 — 객체는 안으로 들어가고, 배열·값·null 은 잎이다 */
    public static void walk(JsonNode patch, BiConsumer<String, JsonNode> visitor) {
        walk("", patch, visitor);
    }

    private static void walk(String prefix, JsonNode node, BiConsumer<String, JsonNode> visitor) {
        if (node != null && node.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                walk(prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey(), e.getValue(), visitor);
            }
        } else {
            visitor.accept(prefix, node);
        }
    }
}
