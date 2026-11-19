package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Control API 헬스체커 응답 해석 (기존 매니저의 {@code parse_health_checker}). 버전마다 모양이 달라 둘 다 받는다.
 *
 * <pre>
 * 3.x  { "name": "/apisix/upstreams/1", "type": "http",
 *        "nodes": [{ "ip", "port", "hostname", "status", "counter": {…} }] }
 * 2.x  { "name": "upstream#/upstreams/1", "src_type": "upstreams", "src_id": "1",
 *        "nodes": [{ "host", "port", … }], "healthy_nodes": [{ "host", "port", … }] }
 * </pre>
 */
public final class UpstreamHealth {

    private UpstreamHealth() {
    }

    /**
     * @param srcType upstreams · routes · services (인라인 upstream 은 그것을 품은 리소스)
     * @param kind    검사 방식 http · https · tcp
     */
    public record Checker(String srcType, String srcId, String kind, List<HealthNode> nodes) {
    }

    /** @param status healthy · unhealthy · mostly_healthy · mostly_unhealthy (2.x 는 healthy/unhealthy) */
    public record HealthNode(String host, String ip, Integer port, String status, Integer success,
                             Integer httpFailure, Integer tcpFailure, Integer timeoutFailure) {
    }

    public static Checker parse(JsonNode v) {
        if (v == null || !v.isObject() || !v.has("nodes") || !v.get("nodes").isArray()) {
            return null;
        }
        String srcType;
        String srcId;
        if (v.has("src_type") && v.has("src_id")) {
            srcType = v.get("src_type").asText();
            srcId = v.get("src_id").asText();
        } else {
            // 3.x: name 이 etcd 키 (/apisix/upstreams/1). 접두어가 있어도 뒤 두 세그먼트만 본다
            String[] segs = ConsumerMapper.text(v, "name").replaceAll("/+$", "").split("/");
            srcId = segs.length >= 1 ? segs[segs.length - 1] : "";
            srcType = segs.length >= 2 ? segs[segs.length - 2] : "";
        }
        JsonNode healthy2x = v.get("healthy_nodes");
        List<HealthNode> nodes = new ArrayList<>();
        for (JsonNode n : v.get("nodes")) {
            String ip = ConsumerMapper.text(n, "ip");
            if (ip.isEmpty()) {
                ip = ConsumerMapper.text(n, "host");
            }
            String host = ConsumerMapper.text(n, "hostname");
            if (host.isEmpty()) {
                host = ip;
            }
            Integer port = n.has("port") && n.get("port").isIntegralNumber() ? n.get("port").asInt() : null;
            String status = ConsumerMapper.text(n, "status");
            if (status.isEmpty()) {
                if (healthy2x != null && healthy2x.isArray()) {
                    boolean found = false;
                    for (JsonNode h : healthy2x) {
                        if (ip.equals(ConsumerMapper.text(h, "host")) && port != null && h.path("port").asInt(-1) == port) {
                            found = true;
                        }
                    }
                    status = found ? "healthy" : "unhealthy";
                } else {
                    status = "unknown";
                }
            }
            JsonNode c = n.get("counter");
            nodes.add(new HealthNode(host, ip, port, status, counter(c, "success"), counter(c, "http_failure"),
                    counter(c, "tcp_failure"), counter(c, "timeout_failure")));
        }
        return new Checker(srcType, srcId, ConsumerMapper.text(v, "type"), List.copyOf(nodes));
    }

    /** {@code GET /v1/healthcheck} — 체커가 없으면 APISIX 가 {@code {}} 를 주기도 한다 (빈 Lua 테이블) */
    public static List<Checker> parseList(JsonNode v) {
        List<Checker> out = new ArrayList<>();
        if (v != null && v.isArray()) {
            for (JsonNode c : v) {
                Checker k = parse(c);
                if (k != null) {
                    out.add(k);
                }
            }
        }
        return out;
    }

    private static Integer counter(JsonNode c, String k) {
        return c != null && c.has(k) && c.get(k).isIntegralNumber() ? c.get(k).asInt() : null;
    }
}
