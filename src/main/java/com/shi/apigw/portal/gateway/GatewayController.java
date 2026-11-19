package com.shi.apigw.portal.gateway;

import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.access.AccessService.ConsumerPermissions;
import com.shi.apigw.portal.auth.PortalPrincipal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 게이트웨이 조회 API — 로그인한 모든 사용자에게 열려 있다.
 *
 * <pre>
 *   GET /api/gateways                         → [{env, label, configured}]
 *   GET /api/gateways/{env}/consumers?refresh → Consumer 목록 (인증 정보 제외) + 내 Consumer 권한
 * </pre>
 * Consumer 상세·저장·삭제·토큰은 {@link ConsumerController}, Route · Service · Upstream 은 {@link ResourceController} 하위 클래스.
 */
@RestController
@RequestMapping("/api/gateways")
public class GatewayController {

    private final GatewayProperties properties;
    private final ConsumerService consumerService;
    private final AccessService accessService;

    public GatewayController(GatewayProperties properties, ConsumerService consumerService, AccessService accessService) {
        this.properties = properties;
        this.consumerService = consumerService;
        this.accessService = accessService;
    }

    @GetMapping
    public List<GatewayInfo> gateways() {
        return Arrays.stream(GatewayEnv.values())
                .map(env -> {
                    GatewayProperties.EnvConfig c = properties.env(env);
                    return new GatewayInfo(env, properties.label(env), c != null && c.configured());
                })
                .toList();
    }

    @GetMapping("/{env}/consumers")
    public ConsumerList consumers(@PathVariable("env") String env,
                                  @RequestParam(name = "refresh", defaultValue = "false") boolean refresh,
                                  @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        CachedListService.Snapshot<ConsumerSummary> s = consumerService.list(e, refresh);
        return new ConsumerList(e, properties.label(e), s.fetchedAt(), s.gatewayVersion(), s.items().size(), s.items(),
                accessService.consumerPermissions(me, e));
    }

    /** @param configured Admin 키와 주소가 설정되어 있는가 (mock 프로필에서도 설정값 기준) */
    public record GatewayInfo(GatewayEnv env, String label, boolean configured) {
    }

    /** @param permissions 이 환경에서 내가 쓸 수 있는 Consumer 기능 (화면의 버튼 표시용 — 실제 차단은 각 API 가 한다) */
    public record ConsumerList(GatewayEnv env, String label, Instant fetchedAt, String gatewayVersion,
                               int total, List<ConsumerSummary> items, ConsumerPermissions permissions) {
    }
}
