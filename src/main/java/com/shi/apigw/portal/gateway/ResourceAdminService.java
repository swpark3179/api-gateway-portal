package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.gateway.GatewayException.Kind;
import com.shi.apigw.portal.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Route · Upstream · Service 상세조회 · 등록 · 수정 · 삭제 (+ Upstream 헬스 상태). 권한 검사는 컨트롤러가 한다.
 *
 * <p>저장 규칙 (기존 api-gateway-manager 와 같음)
 * <ul>
 *   <li>등록: 본문에 id 가 없으면 {@code POST /<path>} (게이트웨이가 id 를 정함), 있으면 {@code PUT /<path>/<id>}</li>
 *   <li>수정: {@code PUT /<path>/<id>}. 본문이 곧 저장될 전체 객체다 (화면이 원본 전체를 편집한다)</li>
 *   <li>보낼 때 {@code id}, {@code create_time}, {@code update_time} 은 뺀다 — id 는 경로로 간다</li>
 *   <li>동시 수정 보호: 화면이 읽을 때의 update_time 과 다르면 409</li>
 * </ul>
 * 다른 리소스가 쓰고 있는 Upstream · Service 는 게이트웨이가 삭제를 거절한다 — 그 사유를 그대로 보여 준다.
 */
@Service
public class ResourceAdminService {

    private final ApisixGateway gateway;
    private final RouteService routes;
    private final UpstreamService upstreams;
    private final ServiceListService services;
    private final AuditService audit;
    private final Clock clock;

    public ResourceAdminService(ApisixGateway gateway, RouteService routes, UpstreamService upstreams,
                                ServiceListService services, AuditService audit, Clock clock) {
        this.gateway = gateway;
        this.routes = routes;
        this.upstreams = upstreams;
        this.services = services;
        this.audit = audit;
        this.clock = clock;
    }

    public Detail detail(ResourceKind kind, GatewayEnv env, String id) {
        return new Detail(kind, env, id, fetch(kind, env, id), clock.instant());
    }

    public Detail create(ResourceKind kind, GatewayEnv env, JsonNode body, String actor) {
        return create(kind, env, body, actor, "신규 등록");
    }

    /** @param note 변경 이력에 남길 설명 (예: 스펙 신규 등록) */
    public Detail create(ResourceKind kind, GatewayEnv env, JsonNode body, String actor, String note) {
        validate(kind, body);
        String id = RouteMapper.idOf(body.get("id"));
        JsonNode saved;
        if (id.isEmpty()) {
            saved = unwrap(kind, env, gateway.post(env, kind.path(), strip(body)).body(), null);
            id = RouteMapper.idOf(saved.get("id"));
        } else {
            try {
                gateway.get(env, kind.path() + "/" + id);
                throw ApiException.conflict("이미 있는 id 입니다: " + id);
            } catch (GatewayException e) {
                if (e.kind() != Kind.NOT_FOUND) {
                    throw e;
                }
            }
            saved = unwrap(kind, env, gateway.put(env, kind.path() + "/" + id, strip(body)).body(), id);
        }
        evict(kind, env);
        audit.record(actor, kind.audit() + "_CREATE", target(kind, env, id), note);
        return new Detail(kind, env, id, saved, clock.instant());
    }

    public Detail update(ResourceKind kind, GatewayEnv env, String id, JsonNode body, Long baseUpdateTime, String actor) {
        validate(kind, body);
        String bodyId = RouteMapper.idOf(body.get("id"));
        if (!bodyId.isEmpty() && !bodyId.equals(id)) {
            throw ApiException.badRequest("id 는 바꿀 수 없습니다. 다른 id 가 필요하면 새로 등록하세요.");
        }
        JsonNode current = fetch(kind, env, id);
        ConsumerAdminService.checkNotModified(current, baseUpdateTime);
        JsonNode saved = unwrap(kind, env, gateway.put(env, kind.path() + "/" + id, strip(body)).body(), id);
        evict(kind, env);
        String changes = ConsumerAdminService.changedPaths(current, saved);
        audit.record(actor, kind.audit() + "_UPDATE", target(kind, env, id), changes == null ? "변경 없음" : "변경: " + changes);
        return new Detail(kind, env, id, saved, clock.instant());
    }

    public void delete(ResourceKind kind, GatewayEnv env, String id, String actor) {
        checkId(id);
        try {
            gateway.delete(env, kind.path() + "/" + id);
        } catch (GatewayException e) {
            if (e.kind() == Kind.NOT_FOUND) {
                throw ApiException.notFound(kind.label() + " 를 찾을 수 없습니다: " + id);
            }
            throw e;
        }
        evict(kind, env);
        audit.record(actor, kind.audit() + "_DELETE", target(kind, env, id), "삭제");
    }

    // ── Upstream 헬스 상태 (Control API) ──────────────────────────

    /** 전체 헬스체커 중 upstream 리소스의 것만 ({@code GET /v1/healthcheck}) */
    public List<UpstreamHealth.Checker> healthAll(GatewayEnv env) {
        ApisixGateway.ControlResponse r = gateway.control(env, "v1/healthcheck");
        if (r.status() == 404 || (r.status() >= 200 && r.status() < 300 && r.body() == null)) {
            throw notControl(env);
        }
        if (r.status() < 200 || r.status() >= 300) {
            throw new GatewayException(Kind.GATEWAY_ERROR, env, "Control API 오류입니다. (HTTP " + r.status() + ")");
        }
        return UpstreamHealth.parseList(r.body()).stream().filter(c -> c.srcType().equals("upstreams")).toList();
    }

    /**
     * 저장된 upstream 하나의 헬스 상태 ({@code GET /v1/healthcheck/upstreams/{id}}).
     * 404 는 오류가 아니다 — APISIX 는 이 upstream 으로 요청이 처음 흘러들 때 헬스체커를 만든다.
     */
    public HealthReport health(GatewayEnv env, String id) {
        checkId(id);
        ApisixGateway.ControlResponse r = gateway.control(env, "v1/healthcheck/upstreams/" + id);
        if (r.status() >= 200 && r.status() < 300) {
            UpstreamHealth.Checker c = UpstreamHealth.parse(r.body());
            if (c == null) {
                throw notControl(env);
            }
            return new HealthReport(c, "");
        }
        if (r.status() == 404) {
            String msg = r.body() == null ? "" : ConsumerMapper.text(r.body(), "error_msg");
            if (msg.isEmpty() || msg.contains("Route Not Found")) {
                throw notControl(env);
            }
            return new HealthReport(null, "헬스체커가 아직 없습니다. checks 를 설정한 뒤 이 Upstream 으로 요청이 들어오면 게이트웨이가 만듭니다. (" + msg + ")");
        }
        throw new GatewayException(Kind.GATEWAY_ERROR, env, "Control API 오류입니다. (HTTP " + r.status() + ")");
    }

    /** @param checker 없으면 null (message 에 사유) */
    public record HealthReport(UpstreamHealth.Checker checker, String message) {
    }

    private static GatewayException notControl(GatewayEnv env) {
        return new GatewayException(Kind.GATEWAY_ERROR, env,
                "Control API 가 아닌 곳이 응답했습니다. control-port 가 게이트웨이(9080)나 Admin API 포트가 아닌지 확인하세요.");
    }

    // ------------------------------------------------------------------------------------------

    private JsonNode fetch(ResourceKind kind, GatewayEnv env, String id) {
        checkId(id);
        try {
            JsonNode v = ConsumerMapper.extractOne(gateway.get(env, kind.path() + "/" + id).body());
            if (v == null) {
                throw ApiException.notFound(kind.label() + " 를 찾을 수 없습니다: " + id);
            }
            return v;
        } catch (GatewayException e) {
            if (e.kind() == Kind.NOT_FOUND) {
                throw ApiException.notFound(kind.label() + " 를 찾을 수 없습니다: " + id + " (이미 삭제되었을 수 있습니다)");
            }
            throw e;
        }
    }

    /** 저장 응답에서 value. 형식이 다르면 다시 읽는다 */
    private JsonNode unwrap(ResourceKind kind, GatewayEnv env, JsonNode resp, String id) {
        JsonNode v = ConsumerMapper.extractOne(resp);
        if (v != null) {
            return v;
        }
        if (id == null) {
            throw new GatewayException(Kind.GATEWAY_ERROR, env, "게이트웨이 응답에서 새 " + kind.label() + " 의 id 를 찾지 못했습니다.");
        }
        return fetch(kind, env, id);
    }

    private static ObjectNode strip(JsonNode body) {
        ObjectNode payload = body.deepCopy();
        ConsumerAdminService.SERVER_FIELDS.forEach(payload::remove);
        return payload;
    }

    private static void validate(ResourceKind kind, JsonNode body) {
        List<String> errors = ResourceValidator.validate(kind, body);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
    }

    private static void checkId(String id) {
        if (id == null || !ResourceValidator.ID.matcher(id).matches()) {
            throw ApiException.badRequest("id 형식이 올바르지 않습니다.");
        }
    }

    private void evict(ResourceKind kind, GatewayEnv env) {
        switch (kind) {
            case ROUTE -> routes.evict(env);
            case UPSTREAM -> {
                upstreams.evict(env);
                services.evict(env); // Service 목록의 upstream 표시가 바뀔 수 있다
            }
            case SERVICE -> services.evict(env);
        }
    }

    private static String target(ResourceKind kind, GatewayEnv env, String id) {
        return kind.path().substring(0, kind.path().length() - 1) + ":" + env.key() + "/" + id;
    }

    /** @param raw 게이트웨이 원본 (상세조회 권한이 있을 때만 내보낸다) */
    public record Detail(ResourceKind kind, GatewayEnv env, String id, JsonNode raw, Instant fetchedAt) {
    }
}
