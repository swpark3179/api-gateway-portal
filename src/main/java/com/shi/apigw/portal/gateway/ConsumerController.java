package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.access.AccessService.ConsumerPermissions;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.web.ApiException;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consumer 상세 · 등록 · 수정 · 삭제 · 토큰 API. 모든 요청은 환경별 권한을 검사한다 (설정 관리자는 통과).
 *
 * <pre>
 *   GET    /api/gateways/{env}/consumers/{username}          상세조회   CONSUMER_VIEW   → 게이트웨이 원본(secret 포함)
 *   GET    /api/gateways/{env}/consumers/{username}/token    상세조회   CONSUMER_VIEW   → 현재 key·secret 으로 서명한 JWT
 *   POST   /api/gateways/{env}/consumers                     등록       CONSUMER_WRITE  {consumer}
 *   PUT    /api/gateways/{env}/consumers/{username}          수정       CONSUMER_WRITE  {consumer, baseUpdateTime}
 *   DELETE /api/gateways/{env}/consumers/{username}          삭제       CONSUMER_DELETE
 *   POST   /api/gateways/{env}/consumers/{username}/token    재발급     CONSUMER_TOKEN  {baseUpdateTime}  → secret 교체
 *   GET    /api/gateways/dev/consumers/{username}/prod       운영 확인  CONSUMER_VIEW(dev)  → 운영에 같은 username 이 있는가
 *   POST   /api/gateways/dev/consumers/{username}/prod       운영 생성  CONSUMER_VIEW(dev) + CONSUMER_WRITE(prod)
 *                                                              → 같은 정보로 운영에 등록, secret(jwt-auth · 개인 식별)만 새로 만든다
 * </pre>
 */
@RestController
@RequestMapping("/api/gateways/{env}/consumers")
public class ConsumerController {

    private final ConsumerAdminService service;
    private final AccessService access;
    private final GatewayProperties properties;

    public ConsumerController(ConsumerAdminService service, AccessService access, GatewayProperties properties) {
        this.service = service;
        this.access = access;
        this.properties = properties;
    }

    @GetMapping("/{username}")
    public DetailResponse detail(@PathVariable("env") String env, @PathVariable("username") String username,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.CONSUMER_VIEW, e);
        return response(service.detail(e, username), me);
    }

    @GetMapping("/{username}/token")
    public JwtTokens.Token token(@PathVariable("env") String env, @PathVariable("username") String username,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.CONSUMER_VIEW, e);
        return service.token(e, username);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DetailResponse create(@PathVariable("env") String env, @RequestBody SaveRequest body,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.CONSUMER_WRITE, e);
        return response(service.create(e, body == null ? null : body.consumer(), me.loginId()), me);
    }

    @PutMapping("/{username}")
    public DetailResponse update(@PathVariable("env") String env, @PathVariable("username") String username,
                                 @RequestBody SaveRequest body, @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.CONSUMER_WRITE, e);
        return response(service.update(e, username, body == null ? null : body.consumer(),
                body == null ? null : body.baseUpdateTime(), me.loginId()), me);
    }

    @DeleteMapping("/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("env") String env, @PathVariable("username") String username,
                       @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.CONSUMER_DELETE, e);
        service.delete(e, username, me.loginId());
    }

    @PostMapping("/{username}/token")
    public ReissueResponse reissue(@PathVariable("env") String env, @PathVariable("username") String username,
                                   @RequestBody(required = false) ReissueRequest body,
                                   @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = GatewayEnv.parse(env);
        access.require(me, PermissionCode.CONSUMER_TOKEN, e);
        ConsumerAdminService.Reissued r = service.reissue(e, username, body == null ? null : body.baseUpdateTime(),
                me.loginId());
        return new ReissueResponse(r.token(), response(r.detail(), me));
    }

    @GetMapping("/{username}/prod")
    public ProdStatus prodStatus(@PathVariable("env") String env, @PathVariable("username") String username,
                                 @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = devOnly(env);
        access.require(me, PermissionCode.CONSUMER_VIEW, e);
        ConsumerAdminService.PeerStatus s = service.peerStatus(GatewayEnv.PROD, username);
        return new ProdStatus(properties.label(GatewayEnv.PROD), s.exists(), s.updateTime(),
                access.hasPermission(me, PermissionCode.CONSUMER_WRITE, GatewayEnv.PROD),
                access.hasPermission(me, PermissionCode.CONSUMER_VIEW, GatewayEnv.PROD));
    }

    @PostMapping("/{username}/prod")
    @ResponseStatus(HttpStatus.CREATED)
    public ProdCreated createInProd(@PathVariable("env") String env, @PathVariable("username") String username,
                                    @AuthenticationPrincipal PortalPrincipal me) {
        GatewayEnv e = devOnly(env);
        access.require(me, PermissionCode.CONSUMER_VIEW, e);
        access.require(me, PermissionCode.CONSUMER_WRITE, GatewayEnv.PROD);
        service.copyWithNewSecrets(e, GatewayEnv.PROD, username, me.loginId());
        return new ProdCreated(GatewayEnv.PROD, properties.label(GatewayEnv.PROD), username);
    }

    private static GatewayEnv devOnly(String env) {
        GatewayEnv e = GatewayEnv.parse(env);
        if (e != GatewayEnv.DEV) {
            throw ApiException.badRequest("운영서버 토큰 생성은 개발 서버 Consumer 에서만 할 수 있습니다.");
        }
        return e;
    }

    private DetailResponse response(ConsumerAdminService.Detail d, PortalPrincipal me) {
        return new DetailResponse(d.env(), properties.label(d.env()), d.username(), d.raw(), d.fetchedAt(),
                access.consumerPermissions(me, d.env()));
    }

    // ------------------------------------------------------------------------------------------

    /**
     * @param consumer       저장할 Consumer 전체 객체 (게이트웨이 원본 형식)
     * @param baseUpdateTime 화면이 읽어 온 원본의 update_time — 그 사이 누가 바꿨으면 409
     */
    public record SaveRequest(JsonNode consumer, Long baseUpdateTime) {
    }

    public record ReissueRequest(Long baseUpdateTime) {
    }

    public record DetailResponse(GatewayEnv env, String label, String username, JsonNode raw, Instant fetchedAt,
                                 ConsumerPermissions permissions) {
    }

    public record ReissueResponse(JwtTokens.Token token, DetailResponse detail) {
    }

    /**
     * @param canCreate 운영 'Consumer 등록·수정' 권한이 있다
     * @param canView   운영 'Consumer 상세조회' 권한이 있다 (만든 뒤 운영 상세·토큰을 볼 수 있는지)
     */
    public record ProdStatus(String label, boolean exists, Long updateTime, boolean canCreate, boolean canView) {
    }

    /** 비밀값은 돌려주지 않는다 — 운영 토큰은 운영 상세(상세조회 권한)에서 본다 */
    public record ProdCreated(GatewayEnv env, String label, String username) {
    }
}
