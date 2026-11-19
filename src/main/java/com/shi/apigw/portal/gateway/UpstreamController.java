package com.shi.apigw.portal.gateway;

import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.auth.PortalPrincipal;
import java.time.Instant;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Upstream API ({@link ResourceController} 공통 + Control API 헬스 상태).
 *
 * <pre>
 *   GET /api/gateways/{env}/upstreams/health       전체 헬스체커 상태    누구나 (노드 주소는 목록에도 있다)
 *   GET /api/gateways/{env}/upstreams/{id}/health  하나의 헬스 상태      UPSTREAM_VIEW
 * </pre>
 */
@RestController
@RequestMapping("/api/gateways/{env}/upstreams")
public class UpstreamController extends ResourceController<UpstreamSummary> {

    public UpstreamController(ResourceAdminService service, UpstreamService lists, AccessService access,
                              GatewayProperties properties) {
        super(ResourceKind.UPSTREAM, service, lists, access, properties);
    }

    @GetMapping("/health")
    public HealthList healthAll(@PathVariable("env") String env) {
        GatewayEnv e = GatewayEnv.parse(env);
        return new HealthList(e, Instant.now(), service.healthAll(e));
    }

    @GetMapping("/{id}/health")
    public ResourceAdminService.HealthReport health(@PathVariable("env") String env, @PathVariable("id") String id,
                                                    @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, kind.view(), e);
        return service.health(e, id);
    }

    public record HealthList(GatewayEnv env, Instant checkedAt, List<UpstreamHealth.Checker> checkers) {
    }
}
