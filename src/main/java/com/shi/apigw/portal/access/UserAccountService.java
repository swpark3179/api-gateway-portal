package com.shi.apigw.portal.access;

import com.shi.apigw.portal.access.AccessViews.GroupRef;
import com.shi.apigw.portal.access.AccessViews.UserDetail;
import com.shi.apigw.portal.access.AccessViews.UserRow;
import com.shi.apigw.portal.auth.AdminRegistry;
import com.shi.apigw.portal.sso.SsoUser;
import com.shi.apigw.portal.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 포털 사용자: 로그인 기록, 사전 등록, 그룹 소속·개인 권한 관리. */
@Service
@Transactional
public class UserAccountService {

    private static final Logger log = LoggerFactory.getLogger(UserAccountService.class);

    /** EPID 형식 (Knox 사용자 고유 ID, 보통 영문 대문자·숫자 20자) — 대문자로 맞춘 뒤 검사한다 */
    private static final Pattern EPID = Pattern.compile("^[A-Z0-9][A-Z0-9._-]{3,63}$");

    private final PortalUserRepository users;
    private final RoleGroupRepository groups;
    private final RoleGroupMemberRepository members;
    private final UserPermissionRepository userPermissions;
    private final AccessService accessService;
    private final AdminRegistry adminRegistry;
    private final AuditService audit;
    private final Clock clock;

    public UserAccountService(PortalUserRepository users, RoleGroupRepository groups,
                              RoleGroupMemberRepository members, UserPermissionRepository userPermissions,
                              AccessService accessService, AdminRegistry adminRegistry, AuditService audit,
                              Clock clock) {
        this.users = users;
        this.groups = groups;
        this.members = members;
        this.userPermissions = userPermissions;
        this.accessService = accessService;
        this.adminRegistry = adminRegistry;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * 로그인하려는 Knox 계정의 사용자 행.
     * EPID 로 찾고, 없으면 EPID 가 비어 있는 예전 행(Knox ID 로 등록)을 Knox ID 로 찾는다.
     */
    @Transactional(readOnly = true)
    public Optional<PortalUser> findForLogin(String rawEpid, String rawLoginId) {
        String epid = normalizeEpid(rawEpid);
        String loginId = blankToNull(AdminRegistry.normalize(rawLoginId));
        if (epid != null) {
            Optional<PortalUser> byEpid = users.findByEpid(epid);
            if (byEpid.isPresent()) {
                return byEpid;
            }
            // EPID 가 이미 채워진 다른 사람의 행은 Knox ID 가 같아도 건드리지 않는다 (Knox ID 재사용)
            return loginId == null ? Optional.empty()
                    : users.findByLoginId(loginId).filter(u -> u.getEpid() == null);
        }
        return loginId == null ? Optional.empty() : users.findByLoginId(loginId);
    }

    /** 포털 사용자 목록에 있는가 (로그인 허용 여부) */
    @Transactional(readOnly = true)
    public boolean isRegistered(String epid, String loginId) {
        return findForLogin(epid, loginId).isPresent();
    }

    /** SSO 로그인 성공 시 사용자 행을 만들거나 Knox 정보로 갱신한다. */
    public PortalUser recordLogin(SsoUser sso) {
        String epid = normalizeEpid(sso.userId());
        String loginId = blankToNull(AdminRegistry.normalize(sso.loginId()));
        if (epid == null && loginId == null) {
            throw new IllegalArgumentException("EP_USERID / EP_LOGINID are empty");
        }
        Instant now = clock.instant();
        PortalUser user = findForLogin(epid, loginId).orElseGet(() -> new PortalUser(epid, null, now, "sso"));
        if (loginId != null && !loginId.equals(user.getLoginId())) {
            // 이 Knox ID 를 쓰던 다른 행이 있으면(퇴사자 ID 재사용 등) 그 행에서 Knox ID 를 뗀다 — 그 행은 EPID 로 남는다
            users.findByLoginId(loginId)
                    .filter(other -> !Objects.equals(other.getId(), user.getId()))
                    .ifPresent(other -> {
                        log.warn("Knox ID {} 가 다른 EPID({}) 의 사용자 행에 묶여 있어 떼어 냅니다.", loginId, other.getEpid());
                        other.clearLoginId();
                        users.saveAndFlush(other);
                    });
        }
        user.linkIdentity(epid, loginId);
        Map<String, String> a = sso.attributes();
        user.updateProfile(a.get(SsoUser.EP_SABUN), a.get(SsoUser.EP_USERNAME), a.get("EP_USERNAME_EN"),
                a.get("EP_DEPTNAME"), a.get("EP_COMPNAME"), a.get(SsoUser.EP_MAIL));
        user.markLogin(now);
        return users.save(user);
    }

    /**
     * 사용자 삭제 — 소속 그룹·개인 권한도 함께 지운다. 다음 로그인부터 막힌다 (설정 관리자는 계속 로그인할 수 있다).
     * 자기 자신은 지울 수 없다.
     */
    public void delete(Long id, Long actorUserId, String actor) {
        PortalUser u = require(id);
        if (Objects.equals(u.getId(), actorUserId)) {
            throw ApiException.badRequest("자기 자신은 삭제할 수 없습니다.");
        }
        List<RoleGroupMember> ms = members.findByUserId(id);
        List<UserPermission> ps = userPermissions.findByUserId(id);
        members.deleteAll(ms);
        userPermissions.deleteAll(ps);
        users.delete(u);
        audit.record(actor, "USER_DELETE", "user:" + u.displayId(),
                "그룹 " + ms.size() + "개 소속, 개인 권한 " + ps.size() + "개와 함께 삭제");
    }

    /**
     * 아직 로그인하지 않은 사람을 EPID 로 미리 등록한다 (먼저 그룹·권한을 줄 수 있도록).
     *
     * @param name 첫 로그인 전까지 목록에 보일 이름 (선택)
     */
    public UserRow register(String rawEpid, String name, String actor) {
        String epid = normalizeEpid(rawEpid);
        if (epid == null || !EPID.matcher(epid).matches()) {
            throw ApiException.badRequest("EPID 형식이 올바르지 않습니다. (Knox 사용자 고유 ID — 영문·숫자 4~64자)");
        }
        if (users.findByEpid(epid).isPresent()) {
            throw ApiException.conflict("이미 등록된 사용자입니다: " + epid);
        }
        PortalUser user = new PortalUser(epid, null, clock.instant(), actor);
        user.updateProfile(null, name, null, null, null, null);
        user = users.save(user);
        audit.record(actor, "USER_REGISTER", "user:" + epid,
                "사전 등록" + (user.getName() == null ? "" : " (" + user.getName() + ")"));
        return toRow(user, List.of(), 0);
    }

    /** EPID 비교 기준: 앞뒤 공백 제거 + 대문자. 비어 있으면 null */
    public static String normalizeEpid(String epid) {
        return blankToNull(epid == null ? null : epid.trim().toUpperCase(Locale.ROOT));
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    @Transactional(readOnly = true)
    public List<UserRow> list(String q) {
        List<PortalUser> found = q == null || q.isBlank()
                ? users.findAllByOrderByLoginIdAsc()
                : users.search(q.trim().toLowerCase());
        Map<Long, RoleGroup> groupById = groups.findAll().stream()
                .collect(Collectors.toMap(RoleGroup::getId, Function.identity()));
        Map<Long, List<GroupRef>> groupsByUser = new HashMap<>();
        for (RoleGroupMember m : members.findAll()) {
            RoleGroup g = groupById.get(m.getGroupId());
            if (g != null) {
                groupsByUser.computeIfAbsent(m.getUserId(), k -> new ArrayList<>()).add(new GroupRef(g.getId(), g.getName()));
            }
        }
        Map<Long, Long> grantCounts = userPermissions.findAll().stream()
                .collect(Collectors.groupingBy(UserPermission::getUserId, Collectors.counting()));
        return found.stream()
                .map(u -> {
                    List<GroupRef> gs = new ArrayList<>(groupsByUser.getOrDefault(u.getId(), List.of()));
                    gs.sort(Comparator.comparing(GroupRef::name, String.CASE_INSENSITIVE_ORDER));
                    return toRow(u, gs, grantCounts.getOrDefault(u.getId(), 0L).intValue());
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public UserDetail detail(Long id) {
        PortalUser u = require(id);
        boolean admin = adminRegistry.isAdmin(u.getLoginId(), u.getEpid());
        return new UserDetail(u.getId(), u.getEpid(), u.getLoginId(), u.getName(), u.getNameEn(), u.getDeptName(),
                u.getCompName(), u.getSabun(), u.getEmail(), admin,
                u.getFirstLoginAt(), u.getLastLoginAt(), u.getCreatedAt(), u.getCreatedBy(),
                groupRefs(u.getId()), directGrants(u.getId()), accessService.effective(u.getId(), admin));
    }

    /** 사용자의 소속 그룹을 주어진 목록으로 바꾼다. */
    public UserDetail setGroups(Long id, List<Long> groupIds, String actor) {
        PortalUser u = require(id);
        Set<Long> want = new LinkedHashSet<>(groupIds == null ? List.of() : groupIds);
        want.remove(null);
        Map<Long, RoleGroup> found = groups.findAllById(want).stream()
                .collect(Collectors.toMap(RoleGroup::getId, Function.identity()));
        if (found.size() != want.size()) {
            throw ApiException.badRequest("존재하지 않는 역할그룹이 포함되어 있습니다.");
        }
        List<RoleGroupMember> current = members.findByUserId(id);
        Set<Long> have = current.stream().map(RoleGroupMember::getGroupId).collect(Collectors.toSet());

        // 바뀐 것만 반영한다 — 그대로인 소속은 added_at/added_by 가 유지된다.
        List<RoleGroupMember> toRemove = current.stream().filter(m -> !want.contains(m.getGroupId())).toList();
        members.deleteAll(toRemove);
        Instant now = clock.instant();
        List<Long> added = new ArrayList<>();
        for (Long gid : want) {
            if (!have.contains(gid)) {
                members.save(new RoleGroupMember(gid, id, now, actor));
                added.add(gid);
            }
        }
        Map<Long, RoleGroup> involved = groups.findAllById(union(have, want)).stream()
                .collect(Collectors.toMap(RoleGroup::getId, Function.identity()));
        String detail = AuditService.diff(names(have, involved), names(want, involved));
        if (detail != null) {
            toRemove.forEach(m -> touch(involved.get(m.getGroupId()), now, actor));
            added.forEach(gid -> touch(involved.get(gid), now, actor));
            audit.record(actor, "USER_GROUPS_SET", "user:" + u.displayId(), detail);
        }
        return detail(id);
    }

    /** 사용자에게 직접 부여한 권한을 주어진 목록으로 바꾼다. */
    public UserDetail setPermissions(Long id, List<Grant> grants, String actor) {
        PortalUser u = require(id);
        Set<Grant> want = validGrants(grants);
        List<UserPermission> current = userPermissions.findByUserId(id);
        Set<Grant> before = new LinkedHashSet<>();
        List<UserPermission> toRemove = new ArrayList<>();
        for (UserPermission p : current) {
            var g = AccessService.toGrant(p.getPermissionCode(), p.getEnv());
            if (g.isPresent() && want.contains(g.get())) {
                before.add(g.get());
            } else {
                g.ifPresent(before::add);
                toRemove.add(p); // 빠진 권한 + 카탈로그에서 사라진 코드 정리
            }
        }
        userPermissions.deleteAll(toRemove);
        Instant now = clock.instant();
        for (Grant g : want) {
            if (!before.contains(g)) {
                userPermissions.save(new UserPermission(id, g, now, actor));
            }
        }
        String detail = AuditService.diff(strings(before), strings(want));
        if (detail != null) {
            audit.record(actor, "USER_PERMISSIONS_SET", "user:" + u.displayId(), detail);
        }
        return detail(id);
    }

    // ------------------------------------------------------------------------------------------

    static Set<Grant> validGrants(List<Grant> grants) {
        Set<Grant> out = new LinkedHashSet<>();
        if (grants == null) {
            return out;
        }
        for (Grant g : grants) {
            if (g == null || g.code() == null || g.env() == null) {
                throw ApiException.badRequest("권한 항목에는 code 와 env 가 모두 필요합니다.");
            }
            out.add(g);
        }
        return out;
    }

    static List<String> strings(Collection<Grant> grants) {
        return grants.stream().map(Grant::toString).toList();
    }

    private PortalUser require(Long id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("사용자를 찾을 수 없습니다."));
    }

    private List<GroupRef> groupRefs(Long userId) {
        List<Long> ids = members.findByUserId(userId).stream().map(RoleGroupMember::getGroupId).toList();
        return groups.findAllById(ids).stream()
                .sorted(Comparator.comparing(RoleGroup::getName, String.CASE_INSENSITIVE_ORDER))
                .map(g -> new GroupRef(g.getId(), g.getName()))
                .toList();
    }

    private List<Grant> directGrants(Long userId) {
        return AccessService.toGrants(userPermissions.findByUserId(userId).stream()
                .map(p -> new String[]{p.getPermissionCode(), p.getEnv()})
                .toList());
    }

    private UserRow toRow(PortalUser u, List<GroupRef> gs, int directGrantCount) {
        return new UserRow(u.getId(), u.getEpid(), u.getLoginId(), u.getName(), u.getDeptName(), u.getSabun(),
                u.getEmail(), adminRegistry.isAdmin(u.getLoginId(), u.getEpid()), u.getFirstLoginAt() == null,
                u.getLastLoginAt(),
                gs, directGrantCount);
    }

    private static Set<Long> union(Collection<Long> a, Collection<Long> b) {
        Set<Long> s = new LinkedHashSet<>(a);
        s.addAll(b);
        return s;
    }

    private static List<String> names(Collection<Long> ids, Map<Long, RoleGroup> groups) {
        return ids.stream().map(groups::get).filter(Objects::nonNull).map(RoleGroup::getName).toList();
    }

    private static void touch(RoleGroup g, Instant at, String actor) {
        if (g != null) {
            g.touch(at, actor);
        }
    }
}
