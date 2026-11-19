package com.shi.apigw.portal.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 답변 안의 ```portal-action 블록 읽기. FabriX 에는 tool calling 이 없어서, 모델이 약속된 JSON 블록을 쓰고 포털이 읽는다.
 */
public final class AiActions {

    private static final Pattern BLOCK = Pattern.compile("```portal-action[ \\t]*\\r?\\n(.*?)```", Pattern.DOTALL);

    private AiActions() {
    }

    /** 조회 요청 — 같은 대상은 한 번만, 최대 max 개 */
    public record ViewRef(AiTarget target, String env, String id) {
        String key() {
            return target.key() + ":" + env + ":" + id;
        }
    }

    public static List<JsonNode> blocks(String text, ObjectMapper mapper) {
        List<JsonNode> out = new ArrayList<>();
        Matcher m = BLOCK.matcher(text == null ? "" : text);
        while (m.find()) {
            try {
                JsonNode n = mapper.readTree(m.group(1).trim());
                if (n != null && n.isObject()) {
                    out.add(n);
                }
            } catch (Exception ignored) {
                // 형식이 틀린 블록은 화면에서 '읽지 못함' 으로 보인다
            }
        }
        return out;
    }

    public static List<ViewRef> views(String text, ObjectMapper mapper, Set<String> seen, int max) {
        Set<String> keys = new LinkedHashSet<>();
        List<ViewRef> out = new ArrayList<>();
        for (JsonNode n : blocks(text, mapper)) {
            if (!"view".equals(n.path("action").asText())) {
                continue;
            }
            AiTarget t;
            try {
                t = AiTarget.parse(n.path("kind").asText());
            } catch (RuntimeException e) {
                continue;
            }
            String env = n.path("env").asText("dev").trim().toLowerCase();
            String id = n.path("id").asText("").trim();
            if (id.isEmpty()) {
                continue;
            }
            ViewRef ref = new ViewRef(t, env, id);
            if (seen.contains(ref.key()) || !keys.add(ref.key())) {
                continue;
            }
            out.add(ref);
            if (out.size() >= max) {
                break;
            }
        }
        return out;
    }
}
