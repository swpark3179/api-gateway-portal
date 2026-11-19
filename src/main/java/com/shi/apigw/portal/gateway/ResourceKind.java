package com.shi.apigw.portal.gateway;

import com.shi.apigw.portal.access.PermissionCode;

/**
 * id 로 식별하는 게이트웨이 리소스 (Route · Upstream · Service). Consumer 는 username 으로 식별해 따로 다룬다.
 *
 * @param path   Admin API 경로 ({@code /apisix/admin/<path>})
 * @param audit  변경 이력 action 접두사 (UPSTREAM_CREATE …)
 */
public enum ResourceKind {
    ROUTE("routes", "Route", "ROUTE",
            PermissionCode.ROUTE_VIEW, PermissionCode.ROUTE_WRITE, PermissionCode.ROUTE_DELETE),
    UPSTREAM("upstreams", "Upstream", "UPSTREAM",
            PermissionCode.UPSTREAM_VIEW, PermissionCode.UPSTREAM_WRITE, PermissionCode.UPSTREAM_DELETE),
    SERVICE("services", "Service", "SERVICE",
            PermissionCode.SERVICE_VIEW, PermissionCode.SERVICE_WRITE, PermissionCode.SERVICE_DELETE);

    private final String path;
    private final String label;
    private final String audit;
    private final PermissionCode view;
    private final PermissionCode write;
    private final PermissionCode delete;

    ResourceKind(String path, String label, String audit, PermissionCode view, PermissionCode write, PermissionCode delete) {
        this.path = path;
        this.label = label;
        this.audit = audit;
        this.view = view;
        this.write = write;
        this.delete = delete;
    }

    public String path() {
        return path;
    }

    public String label() {
        return label;
    }

    public String audit() {
        return audit;
    }

    public PermissionCode view() {
        return view;
    }

    public PermissionCode write() {
        return write;
    }

    public PermissionCode delete() {
        return delete;
    }
}
