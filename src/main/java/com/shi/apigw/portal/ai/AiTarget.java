package com.shi.apigw.portal.ai;

import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.ResourceKind;
import com.shi.apigw.portal.web.ApiException;
import java.util.Locale;

/** AI 가 다룰 수 있는 리소스 종류. 권한 코드와 화면 경로를 함께 가진다 (삭제 권한은 일부러 두지 않는다). */
public enum AiTarget {
    CONSUMER("consumer", "Consumer", "consumers", null, PermissionCode.CONSUMER_VIEW, PermissionCode.CONSUMER_WRITE,
            PermissionCode.CONSUMER_WRITE),
    ROUTE("route", "Route", "routes", ResourceKind.ROUTE, PermissionCode.ROUTE_VIEW, PermissionCode.ROUTE_CREATE,
            PermissionCode.ROUTE_WRITE),
    SERVICE("service", "Service", "services", ResourceKind.SERVICE, PermissionCode.SERVICE_VIEW, PermissionCode.SERVICE_WRITE,
            PermissionCode.SERVICE_WRITE),
    UPSTREAM("upstream", "Upstream", "upstreams", ResourceKind.UPSTREAM, PermissionCode.UPSTREAM_VIEW,
            PermissionCode.UPSTREAM_WRITE, PermissionCode.UPSTREAM_WRITE);

    private final String key;
    private final String label;
    private final String screen;
    private final ResourceKind resourceKind;
    private final PermissionCode view;
    private final PermissionCode create;
    private final PermissionCode write;

    AiTarget(String key, String label, String screen, ResourceKind resourceKind, PermissionCode view, PermissionCode create,
             PermissionCode write) {
        this.key = key;
        this.label = label;
        this.screen = screen;
        this.resourceKind = resourceKind;
        this.view = view;
        this.create = create;
        this.write = write;
    }

    public static AiTarget parse(String value) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        for (AiTarget t : values()) {
            if (t.key.equals(v) || t.screen.equals(v)) {
                return t;
            }
        }
        throw ApiException.badRequest("알 수 없는 종류입니다: " + value + " (consumer · route · service · upstream)");
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    /** Consumer 면 null */
    public ResourceKind resourceKind() {
        return resourceKind;
    }

    public PermissionCode view() {
        return view;
    }

    /** 새로 등록 */
    public PermissionCode create() {
        return create;
    }

    /** 기존 리소스 수정 */
    public PermissionCode write() {
        return write;
    }

    /** 상세 화면 주소 */
    public String link(GatewayEnv env, String id) {
        return "/" + screen + "/" + env.key() + "/" + java.net.URLEncoder.encode(id, java.nio.charset.StandardCharsets.UTF_8);
    }
}
