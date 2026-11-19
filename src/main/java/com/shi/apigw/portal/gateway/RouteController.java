package com.shi.apigw.portal.gateway;

import com.shi.apigw.portal.access.AccessService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Route API — {@link ResourceController} 공통 (목록 · 상세 · 등록 · 수정 · 삭제).
 * 목록은 내부용(internal-) Route 도 포함해 보내고 화면이 기본으로 숨긴다.
 */
@RestController
@RequestMapping("/api/gateways/{env}/routes")
public class RouteController extends ResourceController<RouteSummary> {

    public RouteController(ResourceAdminService service, RouteService lists, AccessService access,
                           GatewayProperties properties) {
        super(ResourceKind.ROUTE, service, lists, access, properties);
    }
}
