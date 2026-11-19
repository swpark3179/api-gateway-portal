package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shi.apigw.portal.gateway.GatewayException.Kind;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * mock 프로필: APISIX Admin API · Control API 흉내. {@code classpath:mock/<리소스>-{env}.json} 으로 시작해
 * 메모리에서 조회·저장·삭제한다 (재기동하면 처음으로 돌아간다).
 *
 * <ul>
 *   <li>Consumer · Route · Upstream · Service: 조회 · 저장 · 삭제</li>
 *   <li>목록은 v3 형식 {@code {total, list:[{key,value}]}}, 단건은 {@code {key, value}}</li>
 *   <li>저장하면 id · create_time · update_time 을 게이트웨이가 채운다. 본문에 그 서버 필드가 있으면 400 —
 *       포털이 저장 전에 빼는지 확인하려는 것</li>
 *   <li>Route·Service 가 쓰는 Upstream, Route 가 쓰는 Service 는 삭제를 거절한다 (실제 게이트웨이처럼)</li>
 *   <li>Control API: checks 가 있는 Upstream 의 헬스체커를 흉내 낸다 (첫 노드 healthy, 나머지 unhealthy)</li>
 * </ul>
 */
@Component
@Profile("mock")
public class MockApisixGateway implements ApisixGateway {

    private static final Logger log = LoggerFactory.getLogger(MockApisixGateway.class);
    private static final String VERSION = "3.11.0-mock";
    private static final List<String> RESOURCES = List.of("consumers", "routes", "upstreams", "services");
    private static final List<String> SERVER_FIELDS = List.of("id", "create_time", "update_time");

    private final ObjectMapper objectMapper;
    private final Clock clock;
    /** env → 리소스 → 식별자(username 또는 id) → 객체 */
    private final Map<GatewayEnv, Map<String, Map<String, ObjectNode>>> store = new EnumMap<>(GatewayEnv.class);
    private final AtomicLong seq = new AtomicLong(1);

    public MockApisixGateway(ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = objectMapper;
        this.clock = clock;
        reset();
        log.warn("*** MOCK 게이트웨이 활성화: classpath:mock/*.json fixture 로 시작하는 메모리 게이트웨이입니다. ***");
    }

    /** fixture 상태로 되돌린다 (테스트용) */
    public synchronized void reset() {
        for (GatewayEnv env : GatewayEnv.values()) {
            Map<String, Map<String, ObjectNode>> byResource = new LinkedHashMap<>();
            for (String resource : RESOURCES) {
                Map<String, ObjectNode> items = new LinkedHashMap<>();
                ClassPathResource fixture = new ClassPathResource("mock/" + resource + "-" + env.key() + ".json");
                try (InputStream in = fixture.getInputStream()) {
                    for (JsonNode v : ConsumerMapper.extractList(objectMapper.readTree(in))) {
                        items.put(keyOf(resource, v), (ObjectNode) v.deepCopy());
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("mock fixture 를 읽지 못했습니다: " + fixture.getPath(), e);
                }
                byResource.put(resource, items);
            }
            store.put(env, byResource);
        }
    }

    @Override
    public synchronized Response get(GatewayEnv env, String path) {
        String[] p = split(env, path);
        Map<String, ObjectNode> items = store.get(env).get(p[0]);
        if (p[1] == null) {
            ObjectNode resp = objectMapper.createObjectNode();
            resp.put("total", items.size());
            ArrayNode list = resp.putArray("list");
            items.values().forEach(v -> list.add(item(p[0], v)));
            return new Response(resp, VERSION);
        }
        ObjectNode v = items.get(p[1]);
        if (v == null) {
            throw new GatewayException(Kind.NOT_FOUND, env, "게이트웨이에 대상이 없습니다. 이미 삭제되었을 수 있습니다.");
        }
        return new Response(item(p[0], v), VERSION);
    }

    @Override
    public synchronized Response put(GatewayEnv env, String path, JsonNode body) {
        String[] p = split(env, path);
        checkBody(env, body);
        String key;
        if (p[0].equals("consumers")) {
            key = body.path("username").asText("");
            if (key.isBlank() || p[1] != null) {
                throw rejected(env, "missing username");
            }
        } else {
            if (p[1] == null) {
                throw rejected(env, "mock: PUT " + p[0] + " 에는 id 가 필요합니다.");
            }
            key = p[1];
        }
        return new Response(item(p[0], save(env, p[0], key, body)), VERSION);
    }

    @Override
    public synchronized Response post(GatewayEnv env, String path, JsonNode body) {
        String[] p = split(env, path);
        if (p[1] != null || p[0].equals("consumers")) {
            throw rejected(env, "mock: POST 는 routes · upstreams · services 목록 경로에만 지원합니다.");
        }
        checkBody(env, body);
        // APISIX 는 자동 id 로 긴 숫자 문자열을 쓴다
        String id = String.valueOf(clock.instant().toEpochMilli() * 1000 + seq.getAndIncrement());
        return new Response(item(p[0], save(env, p[0], id, body)), VERSION);
    }

    @Override
    public synchronized void delete(GatewayEnv env, String path) {
        String[] p = split(env, path);
        if (p[1] == null) {
            throw rejected(env, "mock: 삭제할 대상이 없습니다.");
        }
        Map<String, Map<String, ObjectNode>> all = store.get(env);
        if (!all.get(p[0]).containsKey(p[1])) {
            throw new GatewayException(Kind.NOT_FOUND, env, "게이트웨이에 대상이 없습니다. 이미 삭제되었을 수 있습니다.");
        }
        // 실제 게이트웨이처럼 다른 리소스가 쓰고 있으면 거절한다
        String field = p[0].equals("upstreams") ? "upstream_id" : p[0].equals("services") ? "service_id" : null;
        if (field != null) {
            for (String other : List.of("routes", "services")) {
                for (ObjectNode v : all.get(other).values()) {
                    if (p[1].equals(RouteMapper.idOf(v.get(field)))) {
                        throw rejected(env, "can not delete this " + p[0].substring(0, p[0].length() - 1) + ", "
                                + other.substring(0, other.length() - 1) + " [" + RouteMapper.idOf(v.get("id")) + "] is still using it now");
                    }
                }
            }
        }
        all.get(p[0]).remove(p[1]);
    }

    @Override
    public synchronized ControlResponse control(GatewayEnv env, String path) {
        Map<String, ObjectNode> ups = store.get(env).get("upstreams");
        String p = path.replaceAll("^/+", "");
        if (p.equals("v1/healthcheck")) {
            ArrayNode list = objectMapper.createArrayNode();
            ups.forEach((id, v) -> {
                if (v.has("checks")) {
                    list.add(checker(id, v));
                }
            });
            return new ControlResponse(200, list);
        }
        if (p.startsWith("v1/healthcheck/upstreams/")) {
            String id = p.substring("v1/healthcheck/upstreams/".length());
            ObjectNode v = ups.get(id);
            if (v == null || !v.has("checks")) {
                ObjectNode err = objectMapper.createObjectNode();
                err.put("error_msg", "no checker for upstream [" + id + "]");
                return new ControlResponse(404, err);
            }
            return new ControlResponse(200, checker(id, v));
        }
        ObjectNode err = objectMapper.createObjectNode();
        err.put("error_msg", "404 Route Not Found");
        return new ControlResponse(404, err);
    }

    // ------------------------------------------------------------------------------------------

    private ObjectNode checker(String id, ObjectNode upstream) {
        ObjectNode c = objectMapper.createObjectNode();
        c.put("name", "/apisix/upstreams/" + id);
        c.put("type", upstream.path("checks").path("active").path("type").asText("http"));
        ArrayNode nodes = c.putArray("nodes");
        List<UpstreamSummary.Node> list = UpstreamSummary.nodes(upstream);
        for (int i = 0; i < list.size(); i++) {
            UpstreamSummary.Node n = list.get(i);
            ObjectNode node = nodes.addObject();
            node.put("ip", n.host());
            if (n.port() != null) {
                node.put("port", n.port());
            }
            node.put("status", i == 0 ? "healthy" : "unhealthy");
            ObjectNode counter = node.putObject("counter");
            counter.put("success", i == 0 ? 3 : 0);
            counter.put("http_failure", 0);
            counter.put("tcp_failure", i == 0 ? 0 : 2);
            counter.put("timeout_failure", 0);
        }
        return c;
    }

    private ObjectNode save(GatewayEnv env, String resource, String key, JsonNode body) {
        Map<String, ObjectNode> items = store.get(env).get(resource);
        ObjectNode prev = items.get(key);
        long now = clock.instant().getEpochSecond();
        ObjectNode saved = objectMapper.createObjectNode();
        saved.put("id", key);
        saved.setAll((ObjectNode) body.deepCopy());
        saved.put("create_time", prev != null && prev.has("create_time") ? prev.get("create_time").asLong() : now);
        saved.put("update_time", now);
        items.put(key, saved);
        return saved;
    }

    private void checkBody(GatewayEnv env, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw rejected(env, "invalid JSON body");
        }
        for (String f : SERVER_FIELDS) {
            if (body.has(f)) {
                throw rejected(env, "invalid configuration: additional properties forbidden, found " + f);
            }
        }
    }

    private ObjectNode item(String resource, ObjectNode v) {
        ObjectNode item = objectMapper.createObjectNode();
        item.put("key", "/apisix/" + resource + "/" + keyOf(resource, v));
        item.set("value", v.deepCopy());
        return item;
    }

    private static String keyOf(String resource, JsonNode v) {
        return resource.equals("consumers") ? v.path("username").asText() : RouteMapper.idOf(v.get("id"));
    }

    /** "upstreams/12" → [upstreams, 12], "upstreams" → [upstreams, null] */
    private static String[] split(GatewayEnv env, String path) {
        String[] parts = path.split("/", 2);
        if (!RESOURCES.contains(parts[0])) {
            throw new GatewayException(Kind.GATEWAY_REJECTED, env, "mock: 지원하지 않는 경로입니다: " + path);
        }
        return new String[]{parts[0], parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null};
    }

    private static GatewayException rejected(GatewayEnv env, String detail) {
        return new GatewayException(Kind.GATEWAY_REJECTED, env, "게이트웨이가 요청을 거절했습니다: " + detail);
    }
}
