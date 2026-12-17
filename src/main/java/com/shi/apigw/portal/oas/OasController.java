package com.shi.apigw.portal.oas;

import com.fasterxml.jackson.databind.JsonNode;
import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.access.AccessService.ResourcePermissions;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.GatewayProperties;
import com.shi.apigw.portal.gateway.ResourceAdminService;
import com.shi.apigw.portal.gateway.ResourceController.DetailResponse;
import com.shi.apigw.portal.gateway.ResourceKind;
import com.shi.apigw.portal.gateway.RouteMapper;
import com.shi.apigw.portal.gateway.ServiceListService;
import com.shi.apigw.portal.oas.OasCompareService.CompareResult;
import com.shi.apigw.portal.oas.OasCompareService.ServiceInfo;
import com.shi.apigw.portal.oas.OasParser.OasDoc;
import com.shi.apigw.portal.oas.OasParser.OasOp;
import com.shi.apigw.portal.web.ApiException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 새 Route with Spec — OpenAPI 문서를 읽어 Service 의 Route 와 비교한다.
 *
 * <pre>
 *   GET  ""          화면 준비: 내 권한 + Service 목록 (누구나)
 *   POST "/parse"    스펙 읽기: 올린 파일 내용 또는 Service 의 spec_url      OAS_IMPORT 또는 OAS_ROUTE_CREATE
 *   POST "/compare"  비교: Service · 경로 접두사 · API 목록                  OAS_IMPORT 또는 OAS_ROUTE_CREATE
 *   POST "/routes"   미등록 API 를 새 Route 로 등록 {resource}             OAS_ROUTE_CREATE 또는 ROUTE_CREATE
 * </pre>
 *
 * 'Route 등록' 권한이 있으면 화면은 Route API(POST)로 등록하고, 수정은 언제나 Route API(PUT · 'Route 수정')로 한다.
 * "/routes" 는 'Route 등록' 권한 없이 '신규 등록' 권한만 가진 사용자를 위한 길이다 — 이미 등록된 경로·메서드면 409 로 막는다.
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
    private final ResourceAdminService resources;

    public OasController(OasParser parser, SpecFetcher fetcher, OasCompareService compareService,
                         ServiceListService services, AccessService access, GatewayProperties properties,
                         ResourceAdminService resources) {
        this.resources = resources;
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
        boolean specCreate = access.hasPermission(me, PermissionCode.OAS_ROUTE_CREATE, e);
        return new Context(e, properties.label(e), specCreate || access.hasPermission(me, PermissionCode.OAS_IMPORT, e),
                specCreate,
                access.resourcePermissions(me, e, PermissionCode.ROUTE_VIEW, PermissionCode.ROUTE_CREATE,
                        PermissionCode.ROUTE_WRITE, PermissionCode.ROUTE_DELETE),
                list);
    }

    @PostMapping("/parse")
    public ParseResponse parse(@PathVariable("env") String env, @RequestBody ParseRequest body,
                               @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.requireAny(me, e, PermissionCode.OAS_IMPORT, PermissionCode.OAS_ROUTE_CREATE);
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
        access.requireAny(me, e, PermissionCode.OAS_IMPORT, PermissionCode.OAS_ROUTE_CREATE);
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

    /**
     * 미등록 API → 새 Route. 'Route 등록' 권한이 없어도 '새 Route with Spec 신규 등록' 권한이면 된다.
     * Service 에 같은 경로 × 메서드를 받는 Route 가 이미 있으면 409 — 새로 등록하는 것만 허용한다.
     */
    @PostMapping("/routes")
    @ResponseStatus(HttpStatus.CREATED)
    public DetailResponse createRoute(@PathVariable("env") String env, @RequestBody CreateRouteRequest body,
                                      @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.requireAny(me, e, PermissionCode.OAS_ROUTE_CREATE, PermissionCode.ROUTE_CREATE);
        JsonNode resource = body == null ? null : body.resource();
        if (resource == null || !resource.isObject()) {
            throw ApiException.badRequest("등록할 Route 가 없습니다.");
        }
        String serviceId = RouteMapper.idOf(resource.get("service_id"));
        if (serviceId.isEmpty()) {
            throw ApiException.badRequest("스펙으로 등록하는 Route 는 service_id 가 있어야 합니다.");
        }
        services.list(e, false).items().stream()
                .filter(s -> serviceId.equals(s.id()))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Service '" + serviceId + "' 를 찾을 수 없습니다."));
        List<String> uris = new ArrayList<>();
        textOrArray(resource.get("uri"), uris);
        textOrArray(resource.get("uris"), uris);
        if (uris.isEmpty()) {
            throw ApiException.badRequest("uri 가 없습니다.");
        }
        List<String> methods = new ArrayList<>();
        textOrArray(resource.get("methods"), methods);
        List<String> hits = compareService.findRegistered(e, serviceId, uris, methods);
        if (!hits.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_REGISTERED",
                    "이미 등록된 API 입니다 — 새 Route with Spec 신규 등록은 미등록 API 만 할 수 있습니다. (" + String.join(", ", hits)
                            + ")");
        }
        ResourceAdminService.Detail d = resources.create(ResourceKind.ROUTE, e, resource, me.loginId(), "스펙 신규 등록");
        return new DetailResponse(d.env(), properties.label(d.env()), d.id(), d.raw(), d.fetchedAt(),
                access.resourcePermissions(me, d.env(), PermissionCode.ROUTE_VIEW, PermissionCode.ROUTE_CREATE,
                        PermissionCode.ROUTE_WRITE, PermissionCode.ROUTE_DELETE));
    }

    private static void textOrArray(JsonNode v, List<String> out) {
        if (v == null || v.isNull()) {
            return;
        }
        if (v.isArray()) {
            v.forEach(x -> {
                if (x.isTextual() && !x.asText().isBlank()) {
                    out.add(x.asText().trim());
                }
            });
        } else if (v.isTextual() && !v.asText().isBlank()) {
            out.add(v.asText().trim());
        }
    }

    // ------------------------------------------------------------------------------------------

    /**
     * @param canImport     새 Route with Spec 화면을 쓸 수 있다 (OAS_IMPORT 또는 OAS_ROUTE_CREATE)
     * @param canSpecCreate 미등록 API 를 'Route 등록' 권한 없이 등록할 수 있다 (OAS_ROUTE_CREATE)
     * @param routes        Route 상세조회 · 등록 · 수정 · 삭제 권한 — 비교 결과에서 등록·수정할 수 있는지
     */
    public record Context(GatewayEnv env, String label, boolean canImport, boolean canSpecCreate,
                          ResourcePermissions routes, List<ServiceInfo> services) {
    }

    public record CreateRouteRequest(JsonNode resource) {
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
