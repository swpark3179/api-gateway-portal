package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * APISIX Admin API 응답 → {@link ConsumerSummary} 변환.
 *
 * <p>기존 api-gateway-manager 의 {@code src-tauri/src/apisix/models.rs} 를 옮긴 것이다
 * ({@code extract_list}, {@code find_groups}, {@code to_string_list}, {@code contacts_of}).
 * 읽기 전용이라 그룹의 "저장 위치"는 추적하지 않는다.
 */
public final class ConsumerMapper {

    /** Consumer 인증 플러그인. 게이트웨이의 shi-auth 가 {@code auth_conf.auth_groups} 로 그룹을 읽는다. */
    static final String CONSUMER_AUTH_PLUGIN = "jwt-auth";
    /** 표준 그룹 키 — 언더스코어가 게이트웨이와의 규약이다 (models.rs CONSUMER_GROUPS_KEY 주석 참고). */
    static final String CONSUMER_GROUPS_KEY = "auth_groups";
    /** 표준이 아닌 곳에 그룹이 들어 있는 기존 데이터를 위해 함께 살펴보는 키들 (models.rs GROUP_KEYS). */
    static final List<String> GROUP_KEYS = List.of(
            "auth-groups", "auth_groups", "authGroups", "allowed_groups", "allowed-groups", "groups");
    static final String PERSONAL_AUTH_PLUGIN = "shi-personal-auth";

    private static final Pattern GROUP_SPLIT = Pattern.compile("[,; ]");

    private ConsumerMapper() {
    }

    // ── 목록 응답 ────────────────────────────────────────────────

    /** 목록 응답에서 각 항목의 {@code value} 객체만 뽑아낸다. (v3 · v2 모두 처리) */
    public static List<JsonNode> extractList(JsonNode resp) {
        List<JsonNode> out = new ArrayList<>();
        if (resp == null) {
            return out;
        }
        // v3: { "total": n, "list": [ { "key":…, "value": {…} } ] }
        JsonNode list = resp.get("list");
        if (list != null && list.isArray()) {
            list.forEach(item -> unwrapItem(item, out));
            return out;
        }
        // v2: { "node": { "nodes": [ { "key":…, "value": {…} } ] } }
        JsonNode nodes = resp.path("node").get("nodes");
        if (nodes != null && nodes.isArray()) {
            nodes.forEach(item -> unwrapItem(item, out));
            return out;
        }
        // v2 에서 항목이 하나뿐이면 node 가 객체로 오기도 한다.
        JsonNode node = resp.get("node");
        if (node != null && node.isObject()) {
            unwrapItem(node, out);
        }
        return out;
    }

    /** 단건 응답 {@code {key, value}} (v2 는 {@code {node:{key, value}}}) 에서 value 객체. 없으면 null. */
    public static JsonNode extractOne(JsonNode resp) {
        if (resp == null) {
            return null;
        }
        List<JsonNode> out = new ArrayList<>();
        unwrapItem(resp, out);
        if (out.isEmpty() && resp.has("node")) {
            unwrapItem(resp.get("node"), out);
        }
        return out.isEmpty() ? null : out.get(0);
    }

    private static void unwrapItem(JsonNode item, List<JsonNode> out) {
        if (item == null || !item.isObject()) {
            return;
        }
        JsonNode value = item.get("value");
        if (value != null && value.isObject()) {
            // 일부 버전은 value 안에 id 가 없고 key(/apisix/routes/42)에만 있다 (models.rs unwrap_item)
            JsonNode key = item.get("key");
            if (!value.has("id") && key != null && key.isTextual()) {
                String k = key.asText().replaceAll("/+$", "");
                String last = k.substring(k.lastIndexOf('/') + 1);
                if (!last.isEmpty()) {
                    com.fasterxml.jackson.databind.node.ObjectNode copy = value.deepCopy();
                    copy.put("id", last);
                    value = copy;
                }
            }
            out.add(value);
            return;
        }
        // 일부 배포본은 value 래핑 없이 바로 객체를 준다.
        if (item.has("id") || item.has("username")) {
            out.add(item);
        }
    }

    // ── Consumer ────────────────────────────────────────────────

    public static ConsumerSummary toSummary(JsonNode v) {
        JsonNode plugins = v.get("plugins");
        boolean hasJwt = plugins != null && plugins.has(CONSUMER_AUTH_PLUGIN);
        boolean hasPersonal = plugins != null && plugins.has(PERSONAL_AUTH_PLUGIN);
        Long ts = unix(v, "update_time");
        if (ts == null) {
            ts = unix(v, "create_time");
        }
        return new ConsumerSummary(
                text(v, "username"),
                text(v, "desc"),
                List.copyOf(findGroups(v, CONSUMER_AUTH_PLUGIN, CONSUMER_GROUPS_KEY)),
                List.copyOf(contactsOf(v)),
                hasJwt,
                hasPersonal,
                ts);
    }

    /**
     * Consumer 에서 auth-groups 를 찾는다.
     *
     * <p>탐색 순서: {@code preferred} 플러그인 → 나머지 플러그인 → 최상위. 각 단계에서 표준 키, {@link #GROUP_KEYS} 순으로 본다.
     * 값이 있는 자리를 우선하고, 어디에도 값이 없으면 빈 목록이다.
     */
    static List<String> findGroups(JsonNode v, String preferred, String defaultKey) {
        return locateGroups(v, preferred, defaultKey).groups();
    }

    /**
     * 그룹 목록과 그것이 있던 자리 (models.rs {@code find_groups}).
     * 값이 있는 자리 우선, 어디에도 값이 없으면 키가 있는 첫 자리, 그것도 없으면 기본 자리({@code preferred.defaultKey}).
     */
    static GroupsFound locateGroups(JsonNode v, String preferred, String defaultKey) {
        GroupsFound[] emptyHit = {null};
        JsonNode plugins = v.get("plugins");
        if (plugins != null && plugins.isObject()) {
            GroupsFound found = probe(plugins.get(preferred), preferred, defaultKey, emptyHit);
            if (found != null) {
                return found;
            }
            for (Map.Entry<String, JsonNode> e : plugins.properties()) {
                if (e.getKey().equals(preferred)) {
                    continue;
                }
                found = probe(e.getValue(), e.getKey(), defaultKey, emptyHit);
                if (found != null) {
                    return found;
                }
            }
        }
        GroupsFound top = probe(v, "", defaultKey, emptyHit);
        if (top != null) {
            return top;
        }
        return emptyHit[0] != null ? emptyHit[0] : new GroupsFound(List.of(), preferred, defaultKey);
    }

    /**
     * 권한 검사가 붙어 있는가 (models.rs {@code groups_slot_present}).
     * 그룹 키가 없어도 플러그인이 붙어 있으면 있다고 본다 — 게이트웨이가 요청을 막는 것은 플러그인의 존재다.
     */
    static boolean groupsSlotPresent(JsonNode v, GroupsFound loc) {
        if (loc.plugin().isEmpty()) {
            return v.has(loc.key());
        }
        JsonNode plugins = v.get("plugins");
        return plugins != null && plugins.has(loc.plugin());
    }

    /** 값이 있는 그룹 목록을 찾으면 반환, 없으면 null. 값이 빈 자리는 emptyHit 에 처음 것만 남긴다. */
    private static GroupsFound probe(JsonNode container, String plugin, String defaultKey, GroupsFound[] emptyHit) {
        if (container == null || !container.isObject()) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        keys.add(defaultKey);
        keys.addAll(GROUP_KEYS);
        for (String k : keys) {
            List<String> list = toStringList(container.get(k));
            if (list == null) {
                continue;
            }
            if (!list.isEmpty()) {
                return new GroupsFound(list, plugin, k);
            }
            if (emptyHit[0] == null) {
                emptyHit[0] = new GroupsFound(List.of(), plugin, k);
            }
        }
        return null;
    }

    /** @param plugin 플러그인 이름 ("" 이면 최상위 키) */
    record GroupsFound(List<String> groups, String plugin, String key) {
    }

    /** 문자열 배열 · 콤마(공백/세미콜론) 구분 문자열 · 숫자 배열을 모두 문자열 목록으로 받아들인다. */
    static List<String> toStringList(JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        if (raw.isArray()) {
            for (JsonNode x : raw) {
                if (x.isTextual() || x.isNumber()) {
                    String s = x.asText().trim();
                    if (!s.isEmpty()) {
                        out.add(s);
                    }
                }
            }
            return out;
        }
        if (raw.isTextual()) {
            for (String s : GROUP_SPLIT.split(raw.asText())) {
                String t = s.trim();
                if (!t.isEmpty()) {
                    out.add(t);
                }
            }
            return out;
        }
        return null;
    }

    /**
     * {@code labels} 의 {@code name{n}}/{@code dept{n}} 쌍을 담당자 목록으로 만든다.
     * 숫자 순으로 정렬한다 (문자열 순이면 name10 이 name2 앞에 온다).
     */
    static List<ConsumerSummary.Contact> contactsOf(JsonNode v) {
        JsonNode labels = v.get("labels");
        if (labels == null || !labels.isObject()) {
            return List.of();
        }
        TreeMap<Integer, String[]> acc = new TreeMap<>();
        for (Map.Entry<String, JsonNode> e : labels.properties()) {
            if (!e.getValue().isTextual()) {
                continue;
            }
            String s = e.getValue().asText().trim();
            if (s.isEmpty()) {
                continue;
            }
            Integer n = labelIndex(e.getKey(), "name");
            if (n != null) {
                acc.computeIfAbsent(n, k -> new String[]{"", ""})[0] = s;
                continue;
            }
            n = labelIndex(e.getKey(), "dept");
            if (n != null) {
                acc.computeIfAbsent(n, k -> new String[]{"", ""})[1] = s;
            }
        }
        List<ConsumerSummary.Contact> out = new ArrayList<>();
        for (String[] c : acc.values()) {
            if (!c[0].isBlank() || !c[1].isBlank()) {
                out.add(new ConsumerSummary.Contact(c[0], c[1]));
            }
        }
        return out;
    }

    /** {@code name12} → 12. 앞자리 0(name01)이나 0 은 담당자 키로 보지 않는다 (models.rs label_index). */
    static Integer labelIndex(String key, String prefix) {
        if (!key.startsWith(prefix)) {
            return null;
        }
        String rest = key.substring(prefix.length());
        if (rest.isEmpty() || rest.length() > 9 || !rest.chars().allMatch(Character::isDigit)) {
            return null;
        }
        int n = Integer.parseInt(rest);
        return n >= 1 && rest.equals(Integer.toString(n)) ? n : null;
    }

    static String text(JsonNode v, String key) {
        JsonNode n = v.get(key);
        return n != null && n.isTextual() ? n.asText() : "";
    }

    static Long unix(JsonNode v, String key) {
        JsonNode n = v.get(key);
        return n != null && n.canConvertToLong() && n.isIntegralNumber() ? n.asLong() : null;
    }
}
