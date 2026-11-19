package com.shi.apigw.portal.access;

import com.shi.apigw.portal.gateway.GatewayEnv;
import java.time.Instant;
import java.util.List;

/**
 * 사용자·역할그룹·권한 API 의 응답/요청 모양.
 */
public final class AccessViews {

    private AccessViews() {
    }

    // ── 권한 ────────────────────────────────────────────────────

    /** 카탈로그 한 항목 */
    /** @param enforced 포털이 이 권한으로 실제 기능을 막는가 */
    public record PermissionInfo(PermissionCode code, String category, String label, String description,
                                 boolean enforced) {
        static PermissionInfo of(PermissionCode c) {
            return new PermissionInfo(c, c.category(), c.label(), c.description(), c.enforced());
        }
    }

    public record EnvInfo(GatewayEnv env, String label) {
    }

    public record Catalog(List<PermissionInfo> permissions, List<EnvInfo> envs) {
    }

    /**
     * 유효 권한의 출처.
     *
     * @param type    ADMIN(설정 관리자) / USER(개인 부여) / GROUP(역할그룹)
     * @param groupId type=GROUP 일 때 그룹 id
     * @param name    화면 표시용 (그룹 이름 등)
     */
    public record PermissionSource(String type, Long groupId, String name) {
        static final PermissionSource ADMIN = new PermissionSource("ADMIN", null, "관리자");
        static final PermissionSource USER = new PermissionSource("USER", null, "직접 부여");

        static PermissionSource group(RoleGroup g) {
            return new PermissionSource("GROUP", g.getId(), g.getName());
        }
    }

    public record EffectiveGrant(PermissionCode code, GatewayEnv env, List<PermissionSource> sources) {
    }

    /** @param admin true 면 모든 권한을 가진다 (grants 에 전부 나열됨) */
    public record EffectivePermissions(boolean admin, List<EffectiveGrant> grants) {
    }

    /** 권한 일괄 지정 요청: {@code {"grants":[{"code":"CONSUMER_WRITE","env":"dev"}]}} */
    public record GrantsRequest(List<Grant> grants) {
    }

    // ── 사용자 ──────────────────────────────────────────────────

    public record GroupRef(Long id, String name) {
    }

    public record UserRef(Long id, String epid, String loginId, String name, String deptName) {
        static UserRef of(PortalUser u) {
            return new UserRef(u.getId(), u.getEpid(), u.getLoginId(), u.getName(), u.getDeptName());
        }
    }

    /**
     * @param epid       EPID (등록 기준). 예전에 Knox ID 로 등록하고 아직 로그인하지 않은 사용자는 null
     * @param loginId    Knox ID. EPID 로 등록하고 아직 로그인하지 않은 사용자는 null
     * @param admin      설정 관리자인가
     * @param registered 관리자가 미리 등록했고 아직 로그인한 적 없음
     */
    public record UserRow(Long id, String epid, String loginId, String name, String deptName, String sabun, String email,
                          boolean admin, boolean registered, Instant lastLoginAt,
                          List<GroupRef> groups, int directGrantCount) {
    }

    public record UserDetail(Long id, String epid, String loginId, String name, String nameEn, String deptName, String compName,
                             String sabun, String email, boolean admin,
                             Instant firstLoginAt, Instant lastLoginAt, Instant createdAt, String createdBy,
                             List<GroupRef> groups, List<Grant> grants, EffectivePermissions effective) {
    }

    /**
     * 사용자 사전 등록.
     *
     * @param epid EPID (EP_USERID) — 필수
     * @param name 첫 로그인 전까지 목록에 보일 이름 (선택, 로그인하면 Knox 이름으로 바뀐다)
     */
    public record RegisterUserRequest(String epid, String name) {
    }

    public record UserGroupsRequest(List<Long> groupIds) {
    }

    // ── 역할그룹 ────────────────────────────────────────────────

    public record GroupRow(Long id, String name, String description, int memberCount, int grantCount,
                           Instant updatedAt, String updatedBy) {
    }

    public record GroupDetail(Long id, String name, String description,
                              Instant createdAt, String createdBy, Instant updatedAt, String updatedBy,
                              List<UserRef> members, List<Grant> grants) {
    }

    public record GroupRequest(String name, String description) {
    }

    public record GroupMembersRequest(List<Long> userIds) {
    }

    // ── 이력 ────────────────────────────────────────────────────

    public record AuditRow(Long id, Instant at, String actor, String action, String target, String detail) {
        static AuditRow of(AuditLog a) {
            return new AuditRow(a.getId(), a.getAt(), a.getActor(), a.getAction(), a.getTarget(), a.getDetail());
        }
    }
}
