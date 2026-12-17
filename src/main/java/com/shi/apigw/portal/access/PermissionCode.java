package com.shi.apigw.portal.access;

import java.util.Optional;

/**
 * 관리자가 부여할 수 있는 관리기능 권한 카탈로그.
 *
 * <p>기존 api-gateway-manager 의 관리 명령({@code commands.rs})에서 뽑았다. 권한은 항상
 * 게이트웨이 환경(개발/운영)과 짝을 이뤄 부여한다 — 예: {@code CONSUMER_WRITE @ dev}.
 *
 * <p>DB 에는 {@link #name()} 문자열로 저장한다. 항목을 지우면 이미 저장된 행은 조회 시 무시되므로
 * 이름을 바꾸지 말고 새 항목을 추가한다.
 *
 * <p>{@link #enforced()} 인 권한만 실제 API 를 막는다 ({@link AccessService#require}). 나머지는 아직
 * 해당 기능이 포털에 없어 저장·표시만 한다. Consumer 목록 조회는 권한 없이 로그인한 모두가 쓸 수 있다.
 */
public enum PermissionCode {

    CONSUMER_VIEW("Consumer", "Consumer 상세조회",
            "상세 화면(폼·게이트웨이 원본 JSON)과 JWT 토큰을 조회한다. secret 이 보인다.", true),
    CONSUMER_WRITE("Consumer", "Consumer 등록·수정",
            "Consumer 를 새로 등록하거나 수정한다. 기존 Consumer 를 고치려면 상세조회 권한도 필요하다.", true),
    CONSUMER_DELETE("Consumer", "Consumer 삭제",
            "Consumer 를 게이트웨이에서 삭제한다. 상세조회 권한도 필요하다.", true),
    CONSUMER_TOKEN("Consumer", "토큰 재발급",
            "jwt-auth secret 을 새로 만들어 저장하고 새 토큰을 발급한다. 기존 토큰은 즉시 무효가 된다. 상세조회 권한도 필요하다.", true),

    ROUTE_VIEW("Route", "Route 상세조회", "Route 상세(폼·게이트웨이 원본 JSON)를 조회한다. 목록은 누구나 볼 수 있다.", true),
    ROUTE_CREATE("Route", "Route 등록", "Route 를 새로 등록한다. 기존 Route 를 고치는 것은 'Route 수정' 권한이다.", true),
    ROUTE_WRITE("Route", "Route 수정", "기존 Route 의 경로·권한그룹·proxy-rewrite 등을 수정한다. 상세조회 권한도 필요하다. (새로 등록하려면 'Route 등록')", true),
    ROUTE_DELETE("Route", "Route 삭제", "Route 를 삭제한다. 상세조회 권한도 필요하다.", true),
    OAS_IMPORT("Route", "새 Route with Spec", "API 스펙 파일(OpenAPI 3)을 읽어 Service 의 Route 와 비교한다. 비교 결과로 Route 를 등록하려면 'Route 등록', 수정하려면 'Route 수정' 권한도 필요하다.", true),
    OAS_ROUTE_CREATE("Route", "새 Route with Spec 신규 등록",
            "새 Route with Spec 화면에서 스펙을 비교하고, '미등록' API 만 스펙 값으로 새 Route 로 등록한다 ('Route 등록' 권한 없이). 기존 Route 수정은 할 수 없다.", true),

    SERVICE_VIEW("Service", "Service 상세조회", "Service 상세(폼·게이트웨이 원본 JSON)를 조회한다. 목록은 누구나 볼 수 있다.", true),
    SERVICE_WRITE("Service", "Service 등록·수정", "Service 를 새로 등록하거나 수정한다. 기존 Service 를 고치려면 상세조회 권한도 필요하다.", true),
    SERVICE_DELETE("Service", "Service 삭제", "Service 를 삭제한다. Route 가 쓰고 있으면 게이트웨이가 거절한다. 상세조회 권한도 필요하다.", true),

    UPSTREAM_VIEW("Upstream", "Upstream 상세조회", "Upstream 상세(폼·게이트웨이 원본 JSON)와 노드 헬스 상태를 조회한다. 목록은 누구나 볼 수 있다.", true),
    UPSTREAM_WRITE("Upstream", "Upstream 등록·수정", "Upstream 을 새로 등록하거나 노드·헬스체크 설정을 수정한다. 기존 Upstream 을 고치려면 상세조회 권한도 필요하다.", true),
    UPSTREAM_DELETE("Upstream", "Upstream 삭제", "Upstream 을 삭제한다. Route·Service 가 쓰고 있으면 게이트웨이가 거절한다. 상세조회 권한도 필요하다.", true),

    ADMIN_KEY_ISSUE("기타", "Admin 키 발급", "게이트웨이 Admin API 용 관리 키를 발급한다.", false);

    private final String category;
    private final String label;
    private final String description;
    private final boolean enforced;

    PermissionCode(String category, String label, String description, boolean enforced) {
        this.category = category;
        this.label = label;
        this.description = description;
        this.enforced = enforced;
    }

    /** 포털이 실제로 이 권한으로 기능을 막는가 (false 면 아직 해당 기능이 없어 표시만 한다) */
    public boolean enforced() {
        return enforced;
    }

    public String category() {
        return category;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public static Optional<PermissionCode> find(String code) {
        if (code == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(code.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
