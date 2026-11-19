package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Upstream · Service 저장 전 검증. 게이트웨이가 400 으로만 알려 주는 흔한 실수를 먼저 짚는다.
 * 세부 스키마(checks 등)는 게이트웨이의 검증 결과를 그대로 보여 준다.
 */
public final class ResourceValidator {

    /** APISIX id 스키마 (id_schema): 1~64자, 영문·숫자·-·_·. */
    static final Pattern ID = Pattern.compile("^[a-zA-Z0-9_.\\-]{1,64}$");
    static final Set<String> UPSTREAM_TYPES = Set.of("roundrobin", "chash", "ewma", "least_conn");
    static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS",
            "CONNECT", "TRACE", "PURGE");

    private ResourceValidator() {
    }

    public static List<String> validate(ResourceKind kind, JsonNode v) {
        List<String> errors = new ArrayList<>();
        if (v == null || !v.isObject()) {
            errors.add("JSON 객체({ ... })가 아닙니다.");
            return errors;
        }
        JsonNode id = v.get("id");
        if (id != null && !id.isNull() && !(id.isNumber() || (id.isTextual() && ID.matcher(id.asText()).matches()))) {
            errors.add("id 는 1~64자의 영문·숫자·-·_·. 만 쓸 수 있습니다.");
        }
        maxText(v, "name", 100, errors);
        maxText(v, "desc", 256, errors);
        labels(v.get("labels"), errors);

        if (kind == ResourceKind.ROUTE) {
            routeBody(v, errors);
        } else if (kind == ResourceKind.UPSTREAM) {
            upstreamBody(v, "", errors);
        } else {
            JsonNode up = v.get("upstream_id");
            if (up != null && !up.isNull() && !(up.isNumber() || (up.isTextual() && ID.matcher(up.asText()).matches()))) {
                errors.add("upstream_id 형식이 올바르지 않습니다.");
            }
            JsonNode inline = v.get("upstream");
            if (inline != null && !inline.isNull()) {
                if (!inline.isObject()) {
                    errors.add("upstream 은 객체여야 합니다.");
                } else {
                    upstreamBody(inline, "upstream.", errors);
                }
            }
            JsonNode plugins = v.get("plugins");
            if (plugins != null && !plugins.isNull() && !plugins.isObject()) {
                errors.add("plugins 는 객체여야 합니다.");
            }
        }
        return errors;
    }

    private static void routeBody(JsonNode v, List<String> errors) {
        JsonNode uri = v.get("uri");
        JsonNode uris = v.get("uris");
        boolean hasUri = uri != null && !uri.isNull();
        boolean hasUris = uris != null && !uris.isNull();
        if (!hasUri && !hasUris) {
            errors.add("필수 키 누락: uri (또는 uris)");
        }
        if (hasUri && !(uri.isTextual() && !uri.asText().isBlank())) {
            errors.add("uri 는 비어 있지 않은 문자열이어야 합니다.");
        }
        if (hasUris) {
            if (!uris.isArray() || uris.isEmpty()) {
                errors.add("uris 는 비어 있지 않은 배열이어야 합니다.");
            } else {
                for (JsonNode u : uris) {
                    if (!u.isTextual() || u.asText().isBlank()) {
                        errors.add("uris 의 항목은 비어 있지 않은 문자열이어야 합니다.");
                        break;
                    }
                }
            }
        }
        JsonNode methods = v.get("methods");
        if (methods != null && !methods.isNull()) {
            if (!methods.isArray()) {
                errors.add("methods 는 배열이어야 합니다.");
            } else {
                for (JsonNode m : methods) {
                    if (!m.isTextual() || !METHODS.contains(m.asText())) {
                        errors.add("methods 에 알 수 없는 값이 있습니다: " + m.asText());
                    }
                }
            }
        }
        JsonNode status = v.get("status");
        if (status != null && !status.isNull() && !(status.isIntegralNumber() && (status.asInt() == 0 || status.asInt() == 1))) {
            errors.add("status 는 1(활성) 또는 0(비활성)이어야 합니다.");
        }
        for (String ref : new String[]{"service_id", "upstream_id"}) {
            JsonNode r = v.get(ref);
            if (r != null && !r.isNull() && !(r.isNumber() || (r.isTextual() && ID.matcher(r.asText()).matches()))) {
                errors.add(ref + " 형식이 올바르지 않습니다.");
            }
        }
        JsonNode inline = v.get("upstream");
        if (inline != null && !inline.isNull()) {
            if (!inline.isObject()) {
                errors.add("upstream 은 객체여야 합니다.");
            } else {
                upstreamBody(inline, "upstream.", errors);
            }
        }
        JsonNode plugins = v.get("plugins");
        if (plugins != null && !plugins.isNull()) {
            if (!plugins.isObject()) {
                errors.add("plugins 는 객체여야 합니다.");
            } else {
                JsonNode rewrite = plugins.get("proxy-rewrite");
                JsonNode regex = rewrite == null ? null : rewrite.get("regex_uri");
                if (regex != null && !(regex.isArray() && regex.size() >= 2 && regex.size() % 2 == 0)) {
                    errors.add("plugins.proxy-rewrite.regex_uri 는 [패턴, 치환, …] 짝수 개 배열이어야 합니다.");
                }
            }
        }
    }

    /** Upstream 본문 (Service · Route 의 인라인 upstream 에도 쓴다) */
    private static void upstreamBody(JsonNode v, String p, List<String> errors) {
        JsonNode type = v.get("type");
        if (type != null && !(type.isTextual() && UPSTREAM_TYPES.contains(type.asText()))) {
            errors.add(p + "type 은 roundrobin · chash · ewma · least_conn 중 하나여야 합니다.");
        }
        JsonNode serviceName = v.get("service_name");
        boolean discovery = serviceName != null && serviceName.isTextual() && !serviceName.asText().isBlank();
        if (discovery) {
            if (!v.path("discovery_type").isTextual() || v.path("discovery_type").asText().isBlank()) {
                errors.add(p + "service_name 을 쓰면 discovery_type 도 필요합니다.");
            }
        } else {
            nodes(v.get("nodes"), p, errors);
        }
        JsonNode timeout = v.get("timeout");
        if (timeout != null && !timeout.isNull()) {
            if (!timeout.isObject()) {
                errors.add(p + "timeout 은 객체여야 합니다.");
            } else {
                for (String k : new String[]{"connect", "send", "read"}) {
                    JsonNode t = timeout.get(k);
                    if (t != null && !(t.isNumber() && t.asDouble() > 0)) {
                        errors.add(p + "timeout." + k + " 은 0 보다 큰 숫자(초)여야 합니다.");
                    }
                }
            }
        }
    }

    private static void nodes(JsonNode nodes, String p, List<String> errors) {
        if (nodes == null || nodes.isNull()) {
            errors.add("필수 키 누락: " + p + "nodes (또는 service_name + discovery_type)");
            return;
        }
        if (nodes.isObject()) {
            if (nodes.isEmpty()) {
                errors.add(p + "nodes 가 비어 있습니다. 노드를 하나 이상 넣으세요.");
            }
            for (Map.Entry<String, JsonNode> e : nodes.properties()) {
                if (e.getKey().isBlank()) {
                    errors.add(p + "nodes 의 키는 \"host:port\" 여야 합니다.");
                }
                weight(e.getValue(), p + "nodes[\"" + e.getKey() + "\"]", errors);
            }
            return;
        }
        if (!nodes.isArray()) {
            errors.add(p + "nodes 는 {\"host:port\": weight} 객체나 [{host, port, weight}] 배열이어야 합니다.");
            return;
        }
        if (nodes.isEmpty()) {
            errors.add(p + "nodes 가 비어 있습니다. 노드를 하나 이상 넣으세요.");
        }
        int i = 0;
        for (JsonNode n : nodes) {
            String path = p + "nodes[" + i++ + "]";
            if (!n.isObject()) {
                errors.add(path + " 는 객체여야 합니다.");
                continue;
            }
            if (!n.path("host").isTextual() || n.path("host").asText().isBlank()) {
                errors.add(path + ".host 가 비어 있습니다.");
            }
            JsonNode port = n.get("port");
            if (port != null && !(port.isIntegralNumber() && port.asInt() >= 1 && port.asInt() <= 65535)) {
                errors.add(path + ".port 는 1~65535 정수여야 합니다.");
            }
            if (n.has("weight")) {
                weight(n.get("weight"), path + ".weight", errors);
            }
        }
    }

    private static void weight(JsonNode w, String path, List<String> errors) {
        if (w == null || !w.isIntegralNumber() || w.asInt() < 0) {
            errors.add(path + " 의 weight 는 0 이상의 정수여야 합니다.");
        }
    }

    private static void maxText(JsonNode v, String key, int max, List<String> errors) {
        JsonNode n = v.get(key);
        if (n == null || n.isNull()) {
            return;
        }
        if (!n.isTextual()) {
            errors.add(key + " 는 문자열이어야 합니다.");
        } else if (n.asText().length() > max) {
            errors.add(key + " 는 " + max + "자를 넘을 수 없습니다.");
        }
    }

    private static void labels(JsonNode labels, List<String> errors) {
        if (labels == null || labels.isNull()) {
            return;
        }
        if (!labels.isObject()) {
            errors.add("labels 는 객체여야 합니다.");
            return;
        }
        for (Map.Entry<String, JsonNode> e : labels.properties()) {
            JsonNode val = e.getValue();
            if (!val.isTextual()) {
                errors.add("labels." + e.getKey() + " 는 문자열이어야 합니다.");
            } else if (!ConsumerValidator.LABEL_VALUE.matcher(val.asText()).matches()) {
                errors.add("labels." + e.getKey() + " 에는 공백을 넣을 수 없고 빈 값일 수 없습니다.");
            } else if (val.asText().getBytes(StandardCharsets.UTF_8).length > ConsumerValidator.LABEL_MAX_BYTES) {
                errors.add("labels." + e.getKey() + " 는 256바이트를 넘을 수 없습니다.");
            }
        }
    }
}
