package com.shi.apigw.portal.access;

import com.shi.apigw.portal.access.AccessViews.EffectiveGrant;
import com.shi.apigw.portal.access.AccessViews.EffectivePermissions;
import com.shi.apigw.portal.access.AccessViews.PermissionSource;
import com.shi.apigw.portal.auth.AdminRegistry;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.web.ApiException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 유효 권한 계산.
 *
 * <ul>
 *   <li>설정 관리자: 모든 권한</li>
 *   <li>그 외: 개인에게 직접 부여한 권한 ∪ 소속 역할그룹에 부여한 권한</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class AccessService {

    private final AdminRegistry adminRegistry;
    private final UserPermissionRepository userPermissions;
    private final GroupPermissionRepository groupPermissions;
    private final RoleGroupMemberRepository members;
    private final RoleGroupRepository groups;

    public AccessService(AdminRegistry adminRegistry, UserPermissionRepository userPermissions,
                         GroupPermissionRepository groupPermissions, RoleGroupMemberRepository members,
                         RoleGroupRepository groups) {
        this.adminRegistry = adminRegistry;
        this.userPermissions = userPermissions;
        this.groupPermissions = groupPermissions;
        this.members = members;
        this.groups = groups;
    }

    /** 사용자 행 기준 유효 권한 (설정 관리자 여부는 Knox ID · EPID 로 판정) */
    public EffectivePermissions effective(PortalUser user) {
        return effective(user.getId(), adminRegistry.isAdmin(user.getLoginId(), user.getEpid()));
    }

    /** @param admin 설정 관리자인가 ({@link AdminRegistry#isAdmin}) */
    public EffectivePermissions effective(Long userId, boolean admin) {
        if (admin) {
            List<EffectiveGrant> all = new ArrayList<>();
            for (PermissionCode code : PermissionCode.values()) {
                for (GatewayEnv env : GatewayEnv.values()) {
                    all.add(new EffectiveGrant(code, env, List.of(PermissionSource.ADMIN)));
                }
            }
            return new EffectivePermissions(true, all);
        }

        Map<Grant, List<PermissionSource>> acc = new TreeMap<>(Grant.ORDER);
        for (UserPermission p : userPermissions.findByUserId(userId)) {
            toGrant(p.getPermissionCode(), p.getEnv())
                    .ifPresent(g -> acc.computeIfAbsent(g, k -> new ArrayList<>()).add(PermissionSource.USER));
        }

        List<Long> groupIds = members.findByUserId(userId).stream().map(RoleGroupMember::getGroupId).toList();
        if (!groupIds.isEmpty()) {
            Map<Long, RoleGroup> byId = groups.findAllById(groupIds).stream()
                    .collect(Collectors.toMap(RoleGroup::getId, Function.identity()));
            List<GroupPermission> perms = new ArrayList<>(groupPermissions.findByGroupIdIn(groupIds));
            perms.sort((a, b) -> compareGroupName(byId.get(a.getGroupId()), byId.get(b.getGroupId())));
            for (GroupPermission p : perms) {
                RoleGroup g = byId.get(p.getGroupId());
                if (g == null) {
                    continue;
                }
                toGrant(p.getPermissionCode(), p.getEnv())
                        .ifPresent(grant -> acc.computeIfAbsent(grant, k -> new ArrayList<>()).add(PermissionSource.group(g)));
            }
        }

        List<EffectiveGrant> out = new ArrayList<>();
        acc.forEach((g, sources) -> out.add(new EffectiveGrant(g.code(), g.env(), List.copyOf(sources))));
        return new EffectivePermissions(false, out);
    }

    private boolean isAdmin(PortalPrincipal principal) {
        return principal.admin() || adminRegistry.isAdmin(principal.loginId(), principal.epid());
    }

    /** 이 사용자가 이 환경에서 이 기능을 쓸 수 있는가. 설정 관리자는 항상 true. */
    public boolean hasPermission(PortalPrincipal principal, PermissionCode code, GatewayEnv env) {
        if (principal == null) {
            return false;
        }
        if (isAdmin(principal)) {
            return true;
        }
        return effective(principal.userId(), false).grants().stream()
                .anyMatch(g -> g.code() == code && g.env() == env);
    }

    /**
     * 권한이 없으면 403. 관리 API 의 맨 앞에서 부른다.
     *
     * @throws ApiException 403 FORBIDDEN — 메시지에 필요한 권한과 환경을 적는다
     */
    public void require(PortalPrincipal principal, PermissionCode code, GatewayEnv env) {
        if (!hasPermission(principal, code, env)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "'" + code.label() + "' 권한이 없습니다. (" + env.defaultLabel() + " 서버) 포털 관리자에게 권한을 요청하세요.");
        }
    }

    /** 화면이 버튼을 보이거나 숨길 때 쓰는 Consumer 권한 묶음 (한 번에 계산) */
    public ConsumerPermissions consumerPermissions(PortalPrincipal principal, GatewayEnv env) {
        if (principal == null) {
            return new ConsumerPermissions(false, false, false, false);
        }
        if (isAdmin(principal)) {
            return new ConsumerPermissions(true, true, true, true);
        }
        List<EffectiveGrant> grants = effective(principal.userId(), false).grants();
        java.util.function.Predicate<PermissionCode> has =
                code -> grants.stream().anyMatch(g -> g.code() == code && g.env() == env);
        return new ConsumerPermissions(has.test(PermissionCode.CONSUMER_VIEW), has.test(PermissionCode.CONSUMER_WRITE),
                has.test(PermissionCode.CONSUMER_DELETE), has.test(PermissionCode.CONSUMER_TOKEN));
    }

    /** 상세조회 · 등록/수정 · 삭제 · 토큰 재발급 */
    public record ConsumerPermissions(boolean view, boolean write, boolean delete, boolean token) {
    }

    /** 권한 중 하나라도 있으면 통과, 모두 없으면 403 (첫 권한 이름으로 안내) */
    public void requireAny(PortalPrincipal principal, GatewayEnv env, PermissionCode... codes) {
        for (PermissionCode c : codes) {
            if (hasPermission(principal, c, env)) {
                return;
            }
        }
        String names = String.join("' 또는 '", java.util.Arrays.stream(codes).map(PermissionCode::label).toList());
        throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                "'" + names + "' 권한이 없습니다. (" + env.defaultLabel() + " 서버) 포털 관리자에게 권한을 요청하세요.");
    }

    /**
     * Route · Upstream · Service 처럼 상세조회 · 등록 · 수정 · 삭제 권한으로 나뉘는 리소스의 권한 묶음.
     * Upstream · Service 는 등록과 수정이 같은 권한(*_WRITE)이다.
     */
    public ResourcePermissions resourcePermissions(PortalPrincipal principal, GatewayEnv env, PermissionCode view,
                                                   PermissionCode create, PermissionCode write, PermissionCode delete) {
        if (principal == null) {
            return new ResourcePermissions(false, false, false, false);
        }
        if (isAdmin(principal)) {
            return new ResourcePermissions(true, true, true, true);
        }
        List<EffectiveGrant> grants = effective(principal.userId(), false).grants();
        java.util.function.Predicate<PermissionCode> has =
                code -> grants.stream().anyMatch(g -> g.code() == code && g.env() == env);
        return new ResourcePermissions(has.test(view), has.test(create), has.test(write), has.test(delete));
    }

    /** @param create 새로 등록 · @param write 기존 리소스 수정 */
    public record ResourcePermissions(boolean view, boolean create, boolean write, boolean delete) {
    }

    // ------------------------------------------------------------------------------------------

    /** DB 행 → Grant. 카탈로그에서 빠진 코드나 모르는 환경은 무시한다. */
    static Optional<Grant> toGrant(String code, String env) {
        Optional<PermissionCode> c = PermissionCode.find(code);
        Optional<GatewayEnv> e = GatewayEnv.fromKey(env);
        return c.isPresent() && e.isPresent() ? Optional.of(new Grant(c.get(), e.get())) : Optional.empty();
    }

    static List<Grant> toGrants(Collection<String[]> rows) {
        List<Grant> out = new ArrayList<>();
        for (String[] r : rows) {
            toGrant(r[0], r[1]).ifPresent(out::add);
        }
        out.sort(Grant.ORDER);
        return out;
    }

    private static int compareGroupName(RoleGroup a, RoleGroup b) {
        String an = a == null ? "" : a.getName();
        String bn = b == null ? "" : b.getName();
        return an.compareToIgnoreCase(bn);
    }
}
