package com.shi.apigw.portal.gateway;

import com.shi.apigw.portal.access.AccessService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Service API — {@link ResourceController} 공통 (목록 · 상세 · 등록 · 수정 · 삭제). */
@RestController
@RequestMapping("/api/gateways/{env}/services")
public class ServiceController extends ResourceController<ServiceSummary> {

    public ServiceController(ResourceAdminService service, ServiceListService lists, AccessService access,
                             GatewayProperties properties) {
        super(ResourceKind.SERVICE, service, lists, access, properties);
    }
}
