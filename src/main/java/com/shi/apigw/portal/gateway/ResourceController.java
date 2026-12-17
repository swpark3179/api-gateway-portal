package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.access.AccessService.ResourcePermissions;
import com.shi.apigw.portal.auth.PortalPrincipal;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Upstream · Service 공통 API. 하위 클래스가 경로(/api/gateways/{env}/upstreams 등)와 종류를 정한다.
 *
 * <pre>
 *   GET    ""        목록        로그인 사용자 누구나 (+ 내 권한)
 *   GET    "/{id}"   상세조회    *_VIEW    → 게이트웨이 원본
 *   POST   ""        등록        create    {resource}           (id 가 없으면 게이트웨이가 정한다) — Route 는 ROUTE_CREATE
 *   PUT    "/{id}"   수정        *_WRITE   {resource, baseUpdateTime}
 *   DELETE "/{id}"   삭제        *_DELETE
 * </pre>
 */
public abstract class ResourceController<T> {

    protected final ResourceKind kind;
    protected final ResourceAdminService service;
    protected final CachedListService<T> lists;
    protected final AccessService access;
    protected final GatewayProperties properties;

    protected ResourceController(ResourceKind kind, ResourceAdminService service, CachedListService<T> lists,
                                 AccessService access, GatewayProperties properties) {
        this.kind = kind;
        this.service = service;
        this.lists = lists;
        this.access = access;
        this.properties = properties;
    }

    @GetMapping
    public ListResponse<T> list(@PathVariable("env") String env,
                                @RequestParam(name = "refresh", defaultValue = "false") boolean refresh,
                                @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        CachedListService.Snapshot<T> s = lists.list(e, refresh);
        return new ListResponse<>(e, properties.label(e), s.fetchedAt(), s.gatewayVersion(), s.items().size(), s.items(),
                perms(me, e));
    }

    @GetMapping("/{id}")
    public DetailResponse detail(@PathVariable("env") String env, @PathVariable("id") String id,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, kind.view(), e);
        return response(service.detail(kind, e, id), me);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DetailResponse create(@PathVariable("env") String env, @RequestBody SaveRequest body,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, kind.create(), e);
        return response(service.create(kind, e, body == null ? null : body.resource(), me.loginId()), me);
    }

    @PutMapping("/{id}")
    public DetailResponse update(@PathVariable("env") String env, @PathVariable("id") String id,
                                 @RequestBody SaveRequest body, @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, kind.write(), e);
        return response(service.update(kind, e, id, body == null ? null : body.resource(),
                body == null ? null : body.baseUpdateTime(), me.loginId()), me);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("env") String env, @PathVariable("id") String id,
                       @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, kind.delete(), e);
        service.delete(kind, e, id, me.loginId());
    }

    protected ResourcePermissions perms(PortalPrincipal me, GatewayEnv env) {
        return access.resourcePermissions(me, env, kind.view(), kind.create(), kind.write(), kind.delete());
    }

    private DetailResponse response(ResourceAdminService.Detail d, PortalPrincipal me) {
        return new DetailResponse(d.env(), properties.label(d.env()), d.id(), d.raw(), d.fetchedAt(), perms(me, d.env()));
    }

    /**
     * @param resource       저장할 전체 객체 (게이트웨이 원본 형식)
     * @param baseUpdateTime 화면이 읽어 온 원본의 update_time — 그 사이 누가 바꿨으면 409
     */
    public record SaveRequest(JsonNode resource, Long baseUpdateTime) {
    }

    public record ListResponse<T>(GatewayEnv env, String label, Instant fetchedAt, String gatewayVersion, int total,
                                  List<T> items, ResourcePermissions permissions) {
    }

    public record DetailResponse(GatewayEnv env, String label, String id, JsonNode raw, Instant fetchedAt,
                                 ResourcePermissions permissions) {
    }
}
