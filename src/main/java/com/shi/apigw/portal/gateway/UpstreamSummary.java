package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Upstream 목록 한 줄 (기존 매니저의 {@code UpstreamView}). 로그인한 모두에게 보여 준다.
 * tls 클라이언트 키 같은 원본 필드는 담지 않는다.
 *
 * @param type          로드밸런싱 방식 (없으면 APISIX 기본값 roundrobin)
 * @param nodes         노드 ({@code {"host:port": weight}} 맵과 {@code [{host, port, weight}]} 배열 모두 읽는다)
 * @param nodeLabel     {@code 10.0.0.1:8080 외 2} — 목록·선택 상자 표시용
 * @param timeout       connect/send/read 초 (없는 값은 null)
 * @param activeCheck   {@code checks.active} 가 있는가 (게이트웨이가 주기적으로 노드를 검사)
 * @param passiveCheck  {@code checks.passive} 가 있는가 (실제 요청 결과로 판단)
 * @param serviceName   서비스 디스커버리를 쓰면 그 이름 ({@code service_name}), 아니면 ""
 * @param discoveryType {@code discovery_type} (예: dns, nacos), 아니면 ""
 */
public record UpstreamSummary(
        String id,
        String name,
        String desc,
        String type,
        String scheme,
        List<Node> nodes,
        String nodeLabel,
        Timeout timeout,
        boolean activeCheck,
        boolean passiveCheck,
        String serviceName,
        String discoveryType,
        Long updateTime) {

    public record Node(String host, Integer port, Integer weight) {
        String label() {
            return port == null ? host : host + ":" + port;
        }
    }

    public record Timeout(Double connect, Double send, Double read) {
    }

    static final String DEFAULT_TYPE = "roundrobin";

    public static UpstreamSummary of(JsonNode v) {
        List<Node> nodes = nodes(v);
        JsonNode checks = v.get("checks");
        JsonNode t = v.get("timeout");
        Long ts = ConsumerMapper.unix(v, "update_time");
        if (ts == null) {
            ts = ConsumerMapper.unix(v, "create_time");
        }
        String type = ConsumerMapper.text(v, "type");
        return new UpstreamSummary(
                RouteMapper.idOf(v.get("id")),
                ConsumerMapper.text(v, "name"),
                ConsumerMapper.text(v, "desc"),
                type.isEmpty() ? DEFAULT_TYPE : type,
                ConsumerMapper.text(v, "scheme"),
                nodes,
                nodeLabel(nodes),
                t != null && t.isObject() ? new Timeout(num(t, "connect"), num(t, "send"), num(t, "read")) : new Timeout(null, null, null),
                checks != null && checks.has("active"),
                checks != null && checks.has("passive"),
                ConsumerMapper.text(v, "service_name"),
                ConsumerMapper.text(v, "discovery_type"),
                ts);
    }

    /** {@code nodes} 맵·배열 모두 읽는다 (models.rs all_nodes) */
    static List<Node> nodes(JsonNode upstream) {
        List<Node> out = new ArrayList<>();
        JsonNode nodes = upstream == null ? null : upstream.get("nodes");
        if (nodes == null) {
            return out;
        }
        if (nodes.isObject()) {
            nodes.properties().forEach(e -> {
                String key = e.getKey();
                String host = key;
                Integer port = null;
                int colon = key.lastIndexOf(':');
                // IPv6 [::1]:80 은 괄호 뒤의 콜론만 포트 구분자다
                if (colon > 0 && colon > key.lastIndexOf(']')) {
                    try {
                        port = Integer.parseInt(key.substring(colon + 1));
                        host = key.substring(0, colon);
                    } catch (NumberFormatException ignored) {
                        // 포트가 숫자가 아니면 전체를 host 로 둔다
                    }
                }
                out.add(new Node(host, port, e.getValue().isIntegralNumber() ? e.getValue().asInt() : null));
            });
        } else if (nodes.isArray()) {
            for (JsonNode n : nodes) {
                JsonNode host = n.get("host");
                if (host != null && host.isTextual()) {
                    out.add(new Node(host.asText(), intOrNull(n.get("port")), intOrNull(n.get("weight"))));
                }
            }
        }
        return List.copyOf(out);
    }

    static String nodeLabel(List<Node> nodes) {
        if (nodes.isEmpty()) {
            return "";
        }
        return nodes.size() == 1 ? nodes.get(0).label() : nodes.get(0).label() + " 외 " + (nodes.size() - 1);
    }

    private static Integer intOrNull(JsonNode n) {
        return n != null && n.isIntegralNumber() ? n.asInt() : null;
    }

    private static Double num(JsonNode t, String k) {
        JsonNode n = t.get(k);
        return n != null && n.isNumber() ? n.asDouble() : null;
    }
}
