package com.shi.apigw.portal.oas;

import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.access.AccessService.ResourcePermissions;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.GatewayProperties;
import com.shi.apigw.portal.gateway.ServiceListService;
import com.shi.apigw.portal.oas.OasCompareService.CompareResult;
import com.shi.apigw.portal.oas.OasCompareService.ServiceInfo;
import com.shi.apigw.portal.oas.OasParser.OasDoc;
import com.shi.apigw.portal.oas.OasParser.OasOp;
import com.shi.apigw.portal.web.ApiException;
import java.util.Comparator;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 스펙 비교 — OpenAPI 문서를 읽어 Service 의 Route 와 비교한다.
 *
 * <pre>
 *   GET  ""          화면 준비: 내 권한 + Service 목록 (누구나)
 *   POST "/parse"    스펙 읽기: 올린 파일 내용 또는 Service 의 spec_url      OAS_IMPORT
 *   POST "/compare"  비교: Service · 경로 접두사 · API 목록                  OAS_IMPORT
 * </pre>
 *
 * 등록·수정은 이 API 가 하지 않는다. 화면이 Route API(POST·PUT)를 부르므로 Route 등록·수정 권한이 따로 필요하다.
 */
@RestController
@RequestMapping("/api/gateways/{env}/oas")
public class OasController {

    private final OasParser parser;
    private final SpecFetcher fetcher;
    private final OasCompareService compareService;
    private final ServiceListService services;
    private final AccessService access;
    private final GatewayProperties properties;

    public OasController(OasParser parser, SpecFetcher fetcher, OasCompareService compareService,
                         ServiceListService services, AccessService access, GatewayProperties properties) {
        this.parser = parser;
        this.fetcher = fetcher;
        this.compareService = compareService;
        this.services = services;
        this.access = access;
        this.properties = properties;
    }

    @GetMapping
    public Context context(@PathVariable("env") String env, @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        List<ServiceInfo> list = services.list(e, false).items().stream()
                .map(ServiceInfo::of)
                .sorted(Comparator.comparing(ServiceInfo::id))
                .toList();
        return new Context(e, properties.label(e), access.hasPermission(me, PermissionCode.OAS_IMPORT, e),
                access.resourcePermissions(me, e, PermissionCode.ROUTE_VIEW, PermissionCode.ROUTE_WRITE,
                        PermissionCode.ROUTE_DELETE),
                list);
    }

    @PostMapping("/parse")
    public ParseResponse parse(@PathVariable("env") String env, @RequestBody ParseRequest body,
                               @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.OAS_IMPORT, e);
        if (body != null && body.spec() != null && !body.spec().isBlank()) {
            String name = body.fileName() == null || body.fileName().isBlank() ? "붙여 넣은 문서" : body.fileName().trim();
            return new ParseResponse(parser.parse(body.spec()), new Source("file", name));
        }
        String serviceId = body == null ? null : body.serviceId();
        if (serviceId == null || serviceId.isBlank()) {
            throw ApiException.badRequest("스펙 파일을 올리거나, spec_url 이 있는 Service 를 고르세요.");
        }
        ServiceInfo svc = services.list(e, false).items().stream()
                .filter(s -> serviceId.equals(s.id()))
                .map(ServiceInfo::of)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Service '" + serviceId + "' 를 찾을 수 없습니다."));
        if (svc.specUrl().isBlank()) {
            throw ApiException.badRequest("Service '" + serviceId + "' 에 spec_url(labels.spec_url)이 없습니다. "
                    + "스펙 파일을 직접 올리거나 Service 상세에서 spec_url 을 등록하세요.");
        }
        return new ParseResponse(parser.parse(fetcher.fetch(svc.specUrl())), new Source("url", svc.specUrl()));
    }

    @PostMapping("/compare")
    public CompareResult compare(@PathVariable("env") String env, @RequestBody CompareRequest body,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.OAS_IMPORT, e);
        if (body == null) {
            throw ApiException.badRequest("요청 본문이 없습니다.");
        }
        List<OasOp> ops = body.ops() == null ? List.of() : body.ops();
        for (OasOp op : ops) {
            if (op == null || op.path() == null || op.path().length() > 2000
                    || op.method() == null || !OasParser.METHODS.contains(op.method().trim().toLowerCase())) {
                throw ApiException.badRequest("API 목록 형식이 올바르지 않습니다. 스펙을 다시 불러오세요.");
            }
        }
        return compareService.compare(e, properties.label(e), body.serviceId(), body.prefix(), ops);
    }

    // ------------------------------------------------------------------------------------------

    /**
     * @param canImport API 스펙 비교 권한 (OAS_IMPORT)
     * @param routes    Route 상세조회 · 등록/수정 · 삭제 권한 — 비교 결과에서 등록·수정할 수 있는지
     */
    public record Context(GatewayEnv env, String label, boolean canImport, ResourcePermissions routes,
                          List<ServiceInfo> services) {
    }

    /**
     * @param spec      올린 파일 내용 (YAML / JSON). 비어 있으면 serviceId 의 spec_url 에서 받는다
     * @param fileName  화면 표시용 파일 이름
     */
    public record ParseRequest(String serviceId, String spec, String fileName) {
    }

    /** @param kind file(올린 파일) · url(Service 의 spec_url) */
    public record Source(String kind, String name) {
    }

    public record ParseResponse(OasDoc doc, Source source) {
    }

    public record CompareRequest(String serviceId, String prefix, List<OasOp> ops) {
    }
}
